/* SPDX-License-Identifier: GPL-2.0-only
 * Isolated QEMU-only helper tests. Test device mode is explicitly 0666 so
 * dropped test UIDs can reach the kernel's own policy checks.
 */
#define main hui_base_kernel_test_main
#include "../../../../../kernel/tests/hui_root_init.c"
#undef main

static const char *helper_epoch = "5212157081392578561";
static char helper_output[8192];

static int helper_run(unsigned uid, int mode, int expected, char *const args[],
                      const char *required, int command_must_not_run)
{
    int pipes[2];
    if (pipe(pipes)) return 0;
    pid_t pid = fork();
    if (pid == 0) {
        close(pipes[0]);
        if (dup2(pipes[1], STDOUT_FILENO) < 0 || dup2(pipes[1], STDERR_FILENO) < 0) _exit(90);
        close(pipes[1]);
        if (!drop(uid)) _exit(91);
        if (mode == 1 && prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0)) _exit(92);
        if (mode == 2) {
            struct sock_filter filter[] = {BPF_STMT(BPF_RET|BPF_K, SECCOMP_RET_ALLOW)};
            struct sock_fprog program = {.len=1,.filter=filter};
            if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) ||
                prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &program)) _exit(93);
        }
        execv("/hui_su", args);
        _exit(94);
    }
    close(pipes[1]);
    size_t used = 0;
    while (used < sizeof(helper_output)-1) {
        ssize_t count = read(pipes[0], helper_output+used, sizeof(helper_output)-used-1);
        if (count < 0 && errno == EINTR) continue;
        if (count <= 0) break;
        used += (size_t)count;
    }
    helper_output[used] = 0;
    close(pipes[0]);
    int status=0;
    if (pid <= 0) return 0;
    while (waitpid(pid,&status,0)<0) if (errno != EINTR) return 0;
    int okay = WIFEXITED(status) && WEXITSTATUS(status) == expected &&
               (!required || strstr(helper_output,required)) &&
               (!command_must_not_run || !strstr(helper_output,"HUI_HELPER_EXECUTED"));
    if (!okay) printf("HUI_HELPER_DETAIL uid=%u mode=%d status=%d expected=%d output=%s\n",
                      uid,mode,status,expected,helper_output);
    return okay;
}
static int verify_helper(void)
{
    uid_t ru,eu,su;
    gid_t rg,eg,sg;
    struct __user_cap_header_struct header = {.version=_LINUX_CAPABILITY_VERSION_3};
    struct __user_cap_data_struct caps[2] = {{0},{0}};
    int count=getgroups(0,NULL);
    gid_t groups[16]={0};
    int okay = getresuid(&ru,&eu,&su)==0 && getresgid(&rg,&eg,&sg)==0 &&
               ru==0 && eu==0 && su==0 && rg==0 && eg==0 && sg==0 &&
               count>=0 && count<=16 && getgroups(16,groups)==count &&
               syscall(SYS_capget,&header,caps)==0 &&
               (caps[0].effective & (1U<<CAP_SYS_ADMIN));
    for (int i=0; i<count && i<16; ++i) if (groups[i] != 0) okay=0;
    printf("HUI_HELPER_EXECUTED uid=%u euid=%u suid=%u gid=%u egid=%u sgid=%u groups=%d cap_sys_admin=%u\n",
           ru,eu,su,rg,eg,sg,count,!!(caps[0].effective&(1U<<CAP_SYS_ADMIN)));
    return okay ? 0 : 1;
}
int main(int argc,char **argv)
{
    if (argc==2 && !strcmp(argv[1],"--verify-helper")) return verify_helper();
    if (argc==3 && !strcmp(argv[1],"--exit-status")) return atoi(argv[2]);
    setvbuf(stdout,NULL,_IONBF,0);
    mkdir("/proc",0755); mkdir("/sys",0755); mkdir("/dev",0755);
    check("helper_mount_proc",mount("proc","/proc","proc",0,NULL)==0);
    check("helper_mount_sysfs",mount("sysfs","/sys","sysfs",0,NULL)==0);
    check("helper_mount_test_dev_tmpfs",mount("tmpfs","/dev","tmpfs",0,NULL)==0);
    check("helper_create_dev_null",mknod("/dev/null",S_IFCHR|0666,makedev(1,3))==0);
    expect_lsm=access("/expect-selinux",F_OK)==0;
    check("helper_binary_exists",access("/hui_su",X_OK)==0);
    check("helper_external_su_absent",access("/bin/su",F_OK)!=0 && access("/system/bin/su",F_OK)!=0);
    check("helper_load_own_module",load_module()==0);
    check("helper_test_device_created",create_root_device()==0);
    rootfd=open("/dev/hui_root",O_RDWR|O_CLOEXEC);
    check("helper_open_test_device",rootfd>=0);
    if (rootfd<0) { finish(); return 1; }

    char epoch[32],stale[32];
    snprintf(epoch,sizeof(epoch),"%llu",(unsigned long long)EPOCH);
    snprintf(stale,sizeof(stale),"%llu",(unsigned long long)EPOCH+1);
    helper_epoch=epoch;
    char *info[]={"hui_su","--info",NULL};
    char *grant[]={"hui_su","--exec",(char *)helper_epoch,"--","/init","--verify-helper",NULL};
    char *stale_grant[]={"hui_su","--exec",stale,"--","/init","--verify-helper",NULL};
    char *allow[]={"hui_su","--set-policy","10001","1",epoch,NULL};
    char *deny[]={"hui_su","--set-policy","10001","0",epoch,NULL};
    char *get[]={"hui_su","--get-policy","10001",epoch,NULL};
    char *status[]={"hui_su","--exec",epoch,"--","/init","--exit-status","37",NULL};
    check("helper_unbound_info_read_only",helper_run(APP,0,0,info,"\"manager_uid\":0",1));
    check("helper_unbound_exec_denied",helper_run(APP,0,125,grant,"errno=1 ",1));
    struct hui_root_bootstrap bootstrap=bootstrap_request();
    check("helper_trusted_test_bootstrap",ioctl(rootfd,HUI_ROOT_IOC_BOOTSTRAP,&bootstrap)==0);
    check("helper_bound_info_identifies_manager",helper_run(APP,0,0,info,"\"manager_uid\":10000",1));
    check("helper_unlisted_exec_denied",helper_run(APP,0,125,grant,"errno=1 ",1));
    check("helper_nonmanager_policy_write_denied",helper_run(APP,0,125,allow,"errno=1 ",1));
    check("helper_manager_cli_can_authorize",helper_run(MANAGER,0,0,allow,NULL,1));
    check("helper_manager_cli_readback_authorized",helper_run(MANAGER,0,0,get,"\"allowed\":1",1));
    check("helper_other_uid_denied",helper_run(APP+1,0,125,grant,"errno=1 ",1));
    check("helper_other_android_user_denied",helper_run(APP+100000,0,125,grant,"errno=1 ",1));
    check("helper_stale_epoch_denied",helper_run(APP,0,125,stale_grant,"errno=116 ",1));
    check("helper_no_new_privs_denied",helper_run(APP,1,125,grant,"errno=95 ",1));
    check("helper_seccomp_denied",helper_run(APP,2,125,grant,"errno=95 ",1));
    if (expect_lsm) {
        check("helper_active_selinux_denied_without_command",helper_run(APP,0,125,grant,"errno=95 ",1));
        check("helper_selinux_denies_before_program_exit",helper_run(APP,0,125,status,"errno=95 ",1));
    } else {
        check("helper_authorized_exec_observes_root",helper_run(APP,0,0,grant,"HUI_HELPER_EXECUTED uid=0 euid=0",0));
        check("helper_preserves_program_exit_status",helper_run(APP,0,37,status,NULL,1));
    }
    check("helper_manager_cli_can_revoke",helper_run(MANAGER,0,0,deny,NULL,1));
    check("helper_manager_cli_readback_revoked",helper_run(MANAGER,0,0,get,"\"allowed\":0",1));
    check("helper_revoked_exec_denied",helper_run(APP,0,125,grant,"errno=1 ",1));
    check("helper_revoke_is_idempotent",helper_run(MANAGER,0,0,deny,NULL,1));
    close(rootfd);
    check("helper_closed_descriptors_allow_unload",unload_module()==0);
    check("helper_misc_device_removed",access("/sys/class/misc/hui_root",F_OK)!=0);
    finish();
    return failures ? 1 : 0;
}
