// SPDX-License-Identifier: GPL-2.0-only
/* Runs as init in an isolated ARM64 QEMU guest. No external su is present. */
#define _GNU_SOURCE
#include "../../core/root/uapi/hui_root.h"
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <linux/audit.h>
#include <linux/capability.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <pthread.h>
#include <sched.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/klog.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/reboot.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/utsname.h>
#include <sys/sysmacros.h>
#include <sys/wait.h>
#include <unistd.h>

#define MANAGER 10000U
#define APP 10001U
#define EPOCH UINT64_C(0x4855493200000001)
static int failures, tests, rootfd, expect_lsm;
static void check(const char *name, int ok)
{
    printf("HUI_ROOT_TEST %s %s\n", ok ? "PASS" : "FAIL", name);
    tests++;
    if (!ok) failures++;
}
static void init_request(struct hui_root_request *r, size_t size)
{
    r->abi_version=HUI_ROOT_ABI_VERSION;
    r->struct_size=(__u32)size;
}
static struct hui_root_info info_request(void)
{
    struct hui_root_info v={0};
    init_request(&v.request,sizeof(v));
    return v;
}
static struct hui_root_bootstrap bootstrap_request(void)
{
    struct hui_root_bootstrap v={0};
    init_request(&v.request,sizeof(v));
    v.manager_uid=MANAGER; v.epoch=EPOCH;
    memset(v.manager_signer_sha256,0x31,sizeof(v.manager_signer_sha256));
    return v;
}
static struct hui_root_policy policy_request(unsigned uid,unsigned allowed)
{
    struct hui_root_policy v={0};
    init_request(&v.request,sizeof(v));
    v.epoch=EPOCH; v.uid=uid; v.allowed=allowed;
    return v;
}
static struct hui_root_grant grant_request(void)
{
    struct hui_root_grant v={0};
    init_request(&v.request,sizeof(v));
    v.epoch=EPOCH;
    return v;
}
static int err_ioctl(unsigned long op,void *p,int expected)
{
    errno=0;
    int r=ioctl(rootfd,op,p),e=errno;
    if(r!=-1||e!=expected)
        printf("HUI_ROOT_DETAIL ioctl=%lx r=%d errno=%d expected=%d\n",op,r,e,expected);
    return r==-1&&e==expected;
}
static int wait_ok(pid_t pid)
{
    int st=0;
    if(pid<=0)return 0;
    while(waitpid(pid,&st,0)<0)if(errno!=EINTR)return 0;
    return WIFEXITED(st)&&WEXITSTATUS(st)==0;
}
static int drop(unsigned uid)
{
    return setgroups(0,NULL)==0 && setresgid(uid,uid,uid)==0 &&
           setresuid(uid,uid,uid)==0 && getuid()==uid && geteuid()==uid;
}
static int manager_policy(unsigned uid,unsigned allowed,int expected)
{
    pid_t p=fork();
    if(p==0){
        if(!drop(MANAGER))_exit(9);
        struct hui_root_policy v=policy_request(uid,allowed);
        errno=0;int r=ioctl(rootfd,HUI_ROOT_IOC_SET_POLICY,&v),e=errno;
        if((expected==0&&r!=0)||(expected!=0&&(r!=-1||e!=expected)))
            printf("HUI_ROOT_DETAIL policy uid=%u allowed=%u r=%d errno=%d expected=%d\n",uid,allowed,r,e,expected);
        _exit(expected==0?(r==0?0:1):(r==-1&&e==expected?0:1));
    }
    return wait_ok(p);
}
static int grant_child(unsigned uid,int expected,int mode)
{
    pid_t p=fork();
    if(p==0){
        if(!drop(uid))_exit(9);
        if(mode==1 && prctl(PR_SET_NO_NEW_PRIVS,1,0,0,0))_exit(8);
        if(mode==2){
            struct sock_filter filter[]={BPF_STMT(BPF_RET|BPF_K,SECCOMP_RET_ALLOW)};
            struct sock_fprog prog={.len=1,.filter=filter};
            if(prctl(PR_SET_NO_NEW_PRIVS,1,0,0,0)||prctl(PR_SET_SECCOMP,SECCOMP_MODE_FILTER,&prog))_exit(7);
        }
        struct hui_root_grant v=grant_request();
        if(mode==3)v.epoch++;
        if(mode==4)v.reserved[1]=1;
        errno=0;int r=ioctl(rootfd,HUI_ROOT_IOC_GRANT_SELF,&v),e=errno;
        printf("HUI_ROOT_DETAIL grant caller=%u mode=%d r=%d errno=%d uid=%u euid=%u\n",uid,mode,r,e,getuid(),geteuid());
        if(expected){_exit(r==-1&&e==expected&&getuid()==uid&&geteuid()==uid?0:1);}
        uid_t ru,eu,su;gid_t rg,eg,sg;
        if(r||getresuid(&ru,&eu,&su)||getresgid(&rg,&eg,&sg)||ru||eu||su||rg||eg||sg)_exit(2);
        struct __user_cap_header_struct h={.version=_LINUX_CAPABILITY_VERSION_3};
        struct __user_cap_data_struct caps[2]={{0},{0}};
        if(syscall(SYS_capget,&h,caps)||!(caps[0].effective&(1U<<CAP_SYS_ADMIN)))_exit(3);
        int f=open("/root-secret",O_RDONLY);
        if(f<0)_exit(4);
        char secret[16]={0};ssize_t n=read(f,secret,sizeof(secret));close(f);
        _exit(n==10&&!memcmp(secret,"hui-secret",10)?0:5);
    }
    return wait_ok(p);
}
static void *sleeper(void *unused)
{
    (void)unused;
    while(1)pause();
    return NULL;
}
static int threaded_grant(void)
{
    pid_t p=fork();
    if(p==0){
        if(!drop(APP))_exit(9);
        pthread_t t;
        if(pthread_create(&t,NULL,sleeper,NULL))_exit(8);
        struct hui_root_grant v=grant_request();
        int ok=err_ioctl(HUI_ROOT_IOC_GRANT_SELF,&v,EBUSY);
        _exit(ok&&getuid()==APP?0:1);
    }
    return wait_ok(p);
}
static int load_module(void)
{
    int fd=open("/hui.ko",O_RDONLY);
    if(fd<0)return -1;
    int r=(int)syscall(SYS_finit_module,fd,"",0),e=errno;
    close(fd);errno=e;return r;
}
static int create_root_device(void)
{
    unsigned major=0,minor=0;
    FILE *f=fopen("/sys/class/misc/hui_root/dev","r");
    if(!f)return -1;
    int n=fscanf(f,"%u:%u",&major,&minor);fclose(f);
    if(n!=2)return -1;
    unlink("/dev/hui_root");
    if(mknod("/dev/hui_root",S_IFCHR|0666,makedev(major,minor)))return -1;
    return chmod("/dev/hui_root",0666);
}
static int unload_module(void)
{
    return (int)syscall(SYS_delete_module,"hui_all",O_NONBLOCK);
}
static void finish(void)
{
    char klog[65536];int n=klogctl(3,klog,sizeof(klog)-1);
    if(n>0){klog[n]=0;printf("HUI_KMSG_BEGIN\n%s\nHUI_KMSG_END\n",klog);}
    printf("HUI_ROOT_RESULT tests=%d failures=%d mode=%s\n",tests,failures,expect_lsm?"selinux-denial":"credentials");
    fflush(stdout);sync();reboot(RB_POWER_OFF);
    while(1)pause();
}
static void malformed_tests(void)
{
    struct hui_root_info v=info_request();v.request.abi_version++;
    check("wrong_abi_rejected",err_ioctl(HUI_ROOT_IOC_GET_INFO,&v,EPROTONOSUPPORT));
    v=info_request();v.request.struct_size--;
    check("wrong_struct_size_rejected",err_ioctl(HUI_ROOT_IOC_GET_INFO,&v,EINVAL));
    v=info_request();v.request.flags=1;
    check("unknown_flags_rejected",err_ioctl(HUI_ROOT_IOC_GET_INFO,&v,EINVAL));
    v=info_request();v.request.reserved=1;
    check("request_reserved_rejected",err_ioctl(HUI_ROOT_IOC_GET_INFO,&v,EINVAL));
    v=info_request();v.reserved[3]=1;
    check("info_reserved_rejected",err_ioctl(HUI_ROOT_IOC_GET_INFO,&v,EINVAL));
    check("null_pointer_rejected",err_ioctl(HUI_ROOT_IOC_GET_INFO,NULL,EFAULT));
    check("unknown_ioctl_rejected",err_ioctl(_IO('H',0x7f),&v,ENOTTY));
}
static void manager_validation(void)
{
    pid_t p=fork();
    if(p==0){
        if(!drop(MANAGER))_exit(9);
        struct hui_root_info i=info_request();
        if(ioctl(rootfd,HUI_ROOT_IOC_GET_INFO,&i)||!(i.state_flags&HUI_ROOT_STATE_CALLER_MANAGER))_exit(1);
        struct hui_root_policy v=policy_request(APP,0);
        if(ioctl(rootfd,HUI_ROOT_IOC_GET_POLICY,&v)||v.allowed)_exit(2);
        v=policy_request(APP,1);v.epoch++;
        if(!err_ioctl(HUI_ROOT_IOC_SET_POLICY,&v,ESTALE))_exit(3);
        v=policy_request(APP,1);v.reserved[2]=1;
        if(!err_ioctl(HUI_ROOT_IOC_SET_POLICY,&v,EINVAL))_exit(4);
        v=policy_request(APP,1);v.allowed=2;
        if(!err_ioctl(HUI_ROOT_IOC_SET_POLICY,&v,EINVAL))_exit(5);
        v=policy_request(9999,1);
        if(!err_ioctl(HUI_ROOT_IOC_SET_POLICY,&v,EINVAL))_exit(6);
        v=policy_request(APP,1);
        if(!err_ioctl(HUI_ROOT_IOC_GET_POLICY,&v,EINVAL))_exit(7);
        _exit(0);
    }
    check("manager_identity_epoch_reserved_uid_boolean_validation",wait_ok(p));
}
static void helper_tests(void)
{
    if(access("/hui_su",X_OK)!=0)return;
    pid_t p=fork();
    if(p==0){
        if(!drop(APP))_exit(9);
        char epoch[32];snprintf(epoch,sizeof(epoch),"%llu",(unsigned long long)EPOCH);
        execl("/hui_su","hui_su","--exec",epoch,"--","/init","--verify-helper",(char*)NULL);
        _exit(8);
    }
    check("independent_helper_exec_without_external_su",wait_ok(p));
}
int main(int argc,char **argv)
{
    if(argc==2&&!strcmp(argv[1],"--verify-helper")){
        printf("HUI_ROOT_HELPER uid=%u euid=%u gid=%u\n",getuid(),geteuid(),getgid());
        return getuid()||geteuid()||getgid()?1:0;
    }
    setvbuf(stdout,NULL,_IONBF,0);
    mkdir("/proc",0755);mkdir("/sys",0755);mkdir("/dev",0755);
    check("mount_proc",mount("proc","/proc","proc",0,NULL)==0);
    check("mount_sysfs",mount("sysfs","/sys","sysfs",0,NULL)==0);
    check("mount_test_dev_tmpfs",mount("tmpfs","/dev","tmpfs",0,NULL)==0);
    check("create_dev_null",mknod("/dev/null",S_IFCHR|0666,makedev(1,3))==0);
    expect_lsm=access("/expect-selinux",F_OK)==0;
    struct utsname u;uname(&u);printf("HUI_ROOT_BOOT release=%s machine=%s\n",u.release,u.machine);
    char cmd[2048]={0};int c=open("/proc/cmdline",O_RDONLY);if(c>=0){ssize_t n=read(c,cmd,sizeof(cmd)-1);if(n<0)cmd[0]=0;close(c);}
    printf("HUI_ROOT_CMDLINE %s",cmd);
    check("external_su_absent",access("/bin/su",F_OK)!=0&&access("/system/bin/su",F_OK)!=0);
    int f=open("/root-secret",O_CREAT|O_WRONLY,0600);
    check("protected_file_created",f>=0&&write(f,"hui-secret",10)==10);
    if(f>=0)close(f);
    int r=load_module();
    printf("HUI_ROOT_DETAIL load=%d errno=%d\n",r,errno);
    check("load_development_module",r==0);
    if(r){finish();return 1;}
    check("create_misc_device_node_from_sysfs",create_root_device()==0);
    rootfd=open("/dev/hui_root",O_RDWR|O_CLOEXEC);
    check("open_own_ioctl_device",rootfd>=0);
    if(rootfd<0){finish();return 1;}
    struct hui_root_info info=info_request();
    check("identity_magic_abi_unbound",ioctl(rootfd,HUI_ROOT_IOC_GET_INFO,&info)==0&&
          info.magic==HUI_ROOT_IDENTITY_MAGIC&&!(info.state_flags&HUI_ROOT_STATE_BOUND)&&
          (info.state_flags&HUI_ROOT_STATE_DEVELOPMENT));
    printf("HUI_ROOT_INFO backend=%s build=%s flags=%x\n",info.backend_id,info.build_id,info.state_flags);
    malformed_tests();
    struct hui_root_bootstrap b=bootstrap_request();
    b.epoch=0;check("zero_epoch_bootstrap_rejected",err_ioctl(HUI_ROOT_IOC_BOOTSTRAP,&b,EINVAL));
    b=bootstrap_request();memset(b.manager_signer_sha256,0,sizeof(b.manager_signer_sha256));
    check("empty_signer_bootstrap_rejected",err_ioctl(HUI_ROOT_IOC_BOOTSTRAP,&b,EINVAL));
    pid_t p=fork();
    if(p==0){if(!drop(MANAGER))_exit(9);b=bootstrap_request();_exit(err_ioctl(HUI_ROOT_IOC_BOOTSTRAP,&b,EPERM)?0:1);}
    check("unprivileged_bootstrap_inherited_fd_rejected",wait_ok(p));
    b=bootstrap_request();
    check("trusted_bootstrap_bound_once",ioctl(rootfd,HUI_ROOT_IOC_BOOTSTRAP,&b)==0);
    check("second_bootstrap_cannot_replace_manager",err_ioctl(HUI_ROOT_IOC_BOOTSTRAP,&b,EALREADY));
    info=info_request();
    check("bound_identity_matches_manager_epoch_signer",ioctl(rootfd,HUI_ROOT_IOC_GET_INFO,&info)==0&&
          info.manager_uid==MANAGER&&info.epoch==EPOCH&&!memcmp(info.manager_signer_sha256,b.manager_signer_sha256,32));
    struct hui_root_policy pol=policy_request(APP,1);
    check("root_cannot_act_as_bound_manager",err_ioctl(HUI_ROOT_IOC_SET_POLICY,&pol,EPERM));
    manager_validation();
    check("unlisted_uid_denied_without_credential_change",grant_child(APP,EPERM,0));
    check("manager_can_authorize_full_uid",manager_policy(APP,1,0));
    check("other_uid_cannot_use_inherited_authorized_fd",grant_child(APP+1,EPERM,0));
    check("other_android_user_same_appid_denied",grant_child(APP+100000,EPERM,0));
    p=fork();
    if(p==0){
        if(setresuid(APP,MANAGER,0))_exit(9);
        pol=policy_request(APP+1,1);
        _exit(err_ioctl(HUI_ROOT_IOC_SET_POLICY,&pol,EPERM)?0:1);
    }
    check("manager_requires_real_and_effective_uid",wait_ok(p));
    check("stale_grant_epoch_rejected",grant_child(APP,ESTALE,3));
    check("reserved_grant_fields_rejected",grant_child(APP,EINVAL,4));
    check("no_new_privs_rejected",grant_child(APP,EOPNOTSUPP,1));
    check("seccomp_filter_rejected",grant_child(APP,EOPNOTSUPP,2));
    check("multithreaded_process_rejected",threaded_grant());
    if(expect_lsm){
        check("selinux_confinement_capability_flag",info.state_flags&HUI_ROOT_STATE_ANDROID_CONFINEMENT_UNSUPPORTED);
        check("active_selinux_grant_refused",grant_child(APP,EOPNOTSUPP,0));
    }else{
        check("development_backend_reports_android_confinement_unsupported",info.state_flags&HUI_ROOT_STATE_ANDROID_CONFINEMENT_UNSUPPORTED);
        check("authorized_nonroot_receives_uid0_gid0_capabilities",grant_child(APP,0,0));
        helper_tests();
    }
    check("manager_can_revoke",manager_policy(APP,0,0));
    check("revoked_new_process_denied",grant_child(APP,EPERM,0));
    check("revoke_missing_policy_is_idempotent",manager_policy(APP,0,0));
    p=fork();
    if(p==0){
        if(!drop(MANAGER))_exit(9);
        for(unsigned n=0;n<HUI_ROOT_MAX_POLICIES;n++){
            pol=policy_request(20000+n,1);
            if(ioctl(rootfd,HUI_ROOT_IOC_SET_POLICY,&pol))_exit(1);
        }
        pol=policy_request(30000,1);
        if(!err_ioctl(HUI_ROOT_IOC_SET_POLICY,&pol,ENOSPC))_exit(2);
        pol=policy_request(20000,0);
        if(ioctl(rootfd,HUI_ROOT_IOC_SET_POLICY,&pol))_exit(3);
        pol=policy_request(30000,1);
        _exit(ioctl(rootfd,HUI_ROOT_IOC_SET_POLICY,&pol)==0?0:4);
    }
    check("bounded_policy_table_and_revocation_reclaims_slot",wait_ok(p));
    check("open_root_fd_pins_module",unload_module()==-1&&errno==EWOULDBLOCK);
    close(rootfd);
    check("unload_after_closing_root_fd",unload_module()==0);
    check("root_device_removed_after_unload",access("/sys/class/misc/hui_root",F_OK)!=0);
    check("reload_module",load_module()==0);
    rootfd=open("/dev/hui_root",O_RDWR|O_CLOEXEC);
    info=info_request();
    check("reload_clears_manager_and_policy_state",rootfd>=0&&ioctl(rootfd,HUI_ROOT_IOC_GET_INFO,&info)==0&&
          !(info.state_flags&HUI_ROOT_STATE_BOUND)&&info.policy_count==0);
    if(rootfd>=0)close(rootfd);
    check("final_unload",unload_module()==0);
    finish();return failures?1:0;
}
