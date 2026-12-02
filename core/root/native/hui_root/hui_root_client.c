/* SPDX-License-Identifier: GPL-2.0-only */
#define _GNU_SOURCE
#include "hui_root_client.h"
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/capability.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

_Static_assert(sizeof(struct hui_root_request)==16, "HUI request ABI");
_Static_assert(sizeof(struct hui_root_info)==160, "HUI info ABI");
_Static_assert(sizeof(struct hui_root_bootstrap)==72, "HUI bootstrap ABI");
_Static_assert(sizeof(struct hui_root_policy)==48, "HUI policy ABI");
_Static_assert(sizeof(struct hui_root_grant)==40, "HUI grant ABI");
_Static_assert(offsetof(struct hui_root_info, epoch)==32, "HUI epoch alignment");

static void request_init(struct hui_root_request *r, size_t size) {
    r->abi_version=HUI_ROOT_ABI_VERSION; r->struct_size=(uint32_t)size;
}
static int valid_uid(uint32_t uid) { return uid>=HUI_ROOT_UID_MIN && uid<=HUI_ROOT_UID_MAX; }
static int all_zero(const void *data, size_t size) {
    const unsigned char *p=data;
    for (size_t i=0; i<size; ++i) if (p[i]) return 0;
    return 1;
}
static int request_valid(const struct hui_root_request *r, size_t size) {
    return r->abi_version==HUI_ROOT_ABI_VERSION && r->struct_size==size && !r->flags && !r->reserved;
}
static int string_valid(const char *s, size_t size) {
    size_t length=strnlen(s,size);
    if (!length || length==size) return 0;
    for (size_t i=0; i<length; ++i) if ((unsigned char)s[i]<0x20 || (unsigned char)s[i]>0x7e) return 0;
    return 1;
}
static int call_ioctl(struct hui_root_client *client, unsigned long op, void *arg) {
    if (!client || client->fd<0) return -EBADF;
    errno=0;
    int result=ioctl(client->fd,op,arg);
    /* Never blindly retry a potentially mutating request after EINTR. */
    if (result<0) return errno ? -errno : -EIO;
    return result==0 ? 0 : -EPROTO;
}
int hui_root_query(struct hui_root_client *client, struct hui_root_info *info) {
    if (!info) return -EINVAL;
    memset(info,0,sizeof(*info)); request_init(&info->request,sizeof(*info));
    int error=call_ioctl(client,HUI_ROOT_IOC_GET_INFO,info);
    if (error) return error;
    const uint32_t known=HUI_ROOT_STATE_BOUND|HUI_ROOT_STATE_CALLER_MANAGER|
        HUI_ROOT_STATE_DEVELOPMENT|HUI_ROOT_STATE_ANDROID_CONFINEMENT_UNSUPPORTED;
    if (!request_valid(&info->request,sizeof(*info)) || info->magic!=HUI_ROOT_IDENTITY_MAGIC ||
        (info->state_flags & ~known) || info->max_policies!=HUI_ROOT_MAX_POLICIES ||
        info->policy_count>info->max_policies || info->reserved_info ||
        !all_zero(info->reserved,sizeof(info->reserved)) ||
        !string_valid(info->backend_id,sizeof(info->backend_id)) ||
        !string_valid(info->build_id,sizeof(info->build_id))) return -EPROTO;
    if (info->state_flags & HUI_ROOT_STATE_BOUND) {
        if (!valid_uid(info->manager_uid) || !info->epoch ||
            all_zero(info->manager_signer_sha256,sizeof(info->manager_signer_sha256))) return -EPROTO;
    } else if ((info->state_flags & HUI_ROOT_STATE_CALLER_MANAGER) || info->epoch || info->policy_count) return -EPROTO;
    return 0;
}
int hui_root_client_from_fd(struct hui_root_client *client, int fd) {
    if (!client || client->fd!=-1 || fd<3) return -EINVAL;
    struct stat status;
    if (fstat(fd,&status)<0) return -errno;
    if (!S_ISCHR(status.st_mode)) return -ENOTTY;
    int flags=fcntl(fd,F_GETFL);
    if (flags<0) return -errno;
    if ((flags & O_ACCMODE)!=O_RDWR) return -EACCES;
    int duplicate=fcntl(fd,F_DUPFD_CLOEXEC,3);
    if (duplicate<0) return -errno;
    client->fd=duplicate;
    struct hui_root_info info;
    int error=hui_root_query(client,&info);
    if (error) hui_root_client_close(client);
    return error;
}
int hui_root_client_open(struct hui_root_client *client) {
    if (!client || client->fd!=-1) return -EINVAL;
    int fd=open("/dev/hui_root",O_RDWR|O_CLOEXEC|O_NOFOLLOW);
    if (fd<0) return -errno;
    if (fd<3) {
        int duplicate=fcntl(fd,F_DUPFD_CLOEXEC,3), error=errno;
        close(fd);
        if (duplicate<0) return -error;
        fd=duplicate;
    }
    int error=hui_root_client_from_fd(client,fd);
    close(fd); return error;
}
void hui_root_client_close(struct hui_root_client *client) {
    if (client && client->fd>=0) { int fd=client->fd; client->fd=-1; close(fd); }
}
static int manager_info(struct hui_root_client *client, struct hui_root_info *info) {
    int error=hui_root_query(client,info);
    if (error) return error;
    if (!(info->state_flags & HUI_ROOT_STATE_BOUND)) return -ENXIO;
    if (!(info->state_flags & HUI_ROOT_STATE_CALLER_MANAGER) ||
        getuid()!=info->manager_uid || geteuid()!=info->manager_uid) return -EPERM;
    return 0;
}
int hui_root_get_policy(struct hui_root_client *client,uint32_t uid,struct hui_root_policy *policy) {
    if (!valid_uid(uid) || !policy) return -EINVAL;
    struct hui_root_info info;
    int error=manager_info(client,&info);
    if (error) return error;
    memset(policy,0,sizeof(*policy)); request_init(&policy->request,sizeof(*policy));
    policy->epoch=info.epoch; policy->uid=uid;
    error=call_ioctl(client,HUI_ROOT_IOC_GET_POLICY,policy);
    if (error) return error;
    if (!request_valid(&policy->request,sizeof(*policy)) || policy->epoch!=info.epoch ||
        policy->uid!=uid || policy->allowed>1 || !all_zero(policy->reserved,sizeof(policy->reserved))) return -EPROTO;
    return 0;
}
int hui_root_set_policy(struct hui_root_client *client,uint32_t uid,uint32_t allowed) {
    if (!valid_uid(uid) || allowed>1) return -EINVAL;
    struct hui_root_info info;
    int error=manager_info(client,&info);
    if (error) return error;
    struct hui_root_policy policy={0}; request_init(&policy.request,sizeof(policy));
    policy.epoch=info.epoch; policy.uid=uid; policy.allowed=allowed;
    return call_ioctl(client,HUI_ROOT_IOC_SET_POLICY,&policy);
}
static int read_small_file(const char *path,char *buffer,size_t size) {
    if (!buffer || size<2) return -EINVAL;
    int fd=open(path,O_RDONLY|O_CLOEXEC|O_NOFOLLOW);
    if (fd<0) return -errno;
    size_t used=0; int error=0;
    while (used<size-1) {
        ssize_t count=read(fd,buffer+used,size-1-used);
        if (!count) break;
        if (count<0) { if (errno==EINTR) continue; error=-errno; break; }
        used+=(size_t)count;
    }
    if (!error && used==size-1) {
        char extra; ssize_t count;
        do { count=read(fd,&extra,1); } while (count<0 && errno==EINTR);
        if (count) error=count<0 ? -errno : -EOVERFLOW;
    }
    buffer[used]=0; close(fd);
    return error ? error : (used ? 0 : -EPROTO);
}
static int token_present(const char *list,const char *expected) {
    size_t length=strlen(expected); const char *p=list;
    while (*p) {
        while (*p==',' || *p=='\n' || *p=='\r' || *p==' ' || *p=='\t') ++p;
        const char *start=p;
        while (*p && *p!=',' && *p!='\n' && *p!='\r' && *p!=' ' && *p!='\t') ++p;
        if ((size_t)(p-start)==length && !memcmp(start,expected,length)) return 1;
    }
    return 0;
}
int hui_root_check_environment(struct hui_root_environment *env) {
    if (!env) return -EINVAL;
    *env=(struct hui_root_environment){-1,-1,-1,"confinement_unknown"};
    env->seccomp_mode=prctl(PR_GET_SECCOMP,0L,0L,0L,0L);
    if (env->seccomp_mode<0) { env->reason="seccomp_query_failed"; return -EOPNOTSUPP; }
    if (env->seccomp_mode) { env->reason="seccomp_active"; return -EOPNOTSUPP; }
    env->no_new_privs=prctl(PR_GET_NO_NEW_PRIVS,0L,0L,0L,0L);
    if (env->no_new_privs<0) { env->reason="no_new_privs_query_failed"; return -EOPNOTSUPP; }
    if (env->no_new_privs) { env->reason="no_new_privs_active"; return -EOPNOTSUPP; }
    char buffer[1024];
    int error=read_small_file("/sys/fs/selinux/enforce",buffer,sizeof(buffer));
    if (!error) { env->selinux_active=1; env->reason="selinux_active_unsupported"; return -EOPNOTSUPP; }
    if (error!=-ENOENT && error!=-ENOTDIR) { env->reason="selinux_state_unreadable"; return -EOPNOTSUPP; }
    error=read_small_file("/sys/kernel/security/lsm",buffer,sizeof(buffer));
    if (error) { env->reason="active_lsm_unreadable"; return -EOPNOTSUPP; }
    if (!token_present(buffer,"capability")) { env->reason="active_lsm_unrecognized"; return -EOPNOTSUPP; }
    env->selinux_active=token_present(buffer,"selinux");
    if (env->selinux_active) { env->reason="selinux_active_unsupported"; return -EOPNOTSUPP; }
    env->reason="linux_prototype_only"; return 0;
}
static int one_thread(void) {
    DIR *dir=opendir("/proc/self/task");
    if (!dir) return -errno;
    int count=0,error=0; struct dirent *entry; errno=0;
    while ((entry=readdir(dir))) {
        if (entry->d_name[0]=='.') continue;
        const char *p=entry->d_name;
        while (*p>='0' && *p<='9') ++p;
        if (*p) { error=-EPROTO; break; }
        if (++count>1) { error=-EBUSY; break; }
    }
    if (!error && errno) error=-errno;
    closedir(dir); return error ? error : (count==1 ? 0 : -EPROTO);
}
int hui_root_read_credentials(struct hui_root_credentials *c) {
    if (!c) return -EINVAL;
    memset(c,0,sizeof(*c)); uid_t uid,euid,suid; gid_t gid,egid,sgid;
    if (getresuid(&uid,&euid,&suid)<0 || getresgid(&gid,&egid,&sgid)<0) return -errno;
    c->uid=uid; c->euid=euid; c->suid=suid; c->gid=gid; c->egid=egid; c->sgid=sgid;
    c->group_count=getgroups(0,NULL);
    if (c->group_count<0) return -errno;
    if (c->group_count==1) {
        gid_t group; int count=getgroups(1,&group);
        if (count<0) return -errno;
        if (count!=1) return -EPROTO;
        c->first_group=group;
    }
    char buffer[32]; int error=read_small_file("/proc/sys/kernel/cap_last_cap",buffer,sizeof(buffer));
    if (error) return error;
    char *end=NULL; errno=0; unsigned long last=strtoul(buffer,&end,10);
    if (errno || end==buffer || last>63) return -EOPNOTSUPP;
    while (*end=='\n' || *end=='\r') ++end;
    if (*end) return -EPROTO;
    c->last_cap=(uint32_t)last;
    struct __user_cap_header_struct header={.version=_LINUX_CAPABILITY_VERSION_3,.pid=0};
    struct __user_cap_data_struct data[2]={{0}};
    if (syscall(SYS_capget,&header,data)<0) return -errno;
    c->effective=((uint64_t)data[1].effective<<32)|data[0].effective;
    c->permitted=((uint64_t)data[1].permitted<<32)|data[0].permitted;
    c->inheritable=((uint64_t)data[1].inheritable<<32)|data[0].inheritable;
    for (unsigned int cap=0;cap<=last;++cap) {
        int bounding=prctl(PR_CAPBSET_READ,(unsigned long)cap,0L,0L,0L);
        if (bounding<0) return -errno;
        int ambient=prctl(PR_CAP_AMBIENT,PR_CAP_AMBIENT_IS_SET,(unsigned long)cap,0L,0L);
        if (ambient<0) return -errno;
        if (bounding) c->bounding|=UINT64_C(1)<<cap;
        if (ambient) c->ambient|=UINT64_C(1)<<cap;
    }
    return 0;
}
int hui_root_verify_root_credentials(const struct hui_root_credentials *c) {
    if (!c || c->last_cap>63) return -EINVAL;
    if (c->uid || c->euid || c->suid || c->gid || c->egid || c->sgid || c->group_count!=1 || c->first_group) return -EACCES;
    uint64_t full=c->last_cap==63 ? UINT64_MAX : (UINT64_C(1)<<(c->last_cap+1))-UINT64_C(1);
    if (c->effective!=full || c->permitted!=full || c->bounding!=full || c->inheritable || c->ambient) return -EACCES;
    return 0;
}
int hui_root_grant_self(struct hui_root_client *client,struct hui_root_environment *env,struct hui_root_credentials *c) {
    if (!env || !c) return -EINVAL;
    *env=(struct hui_root_environment){-1,-1,-1,"not_checked"};
    memset(c,0,sizeof(*c));
    struct hui_root_info info; int error=hui_root_query(client,&info);
    if (error) return error;
    if (!(info.state_flags & HUI_ROOT_STATE_BOUND)) return -ENXIO;
    error=hui_root_check_environment(env);
    if (error) return error;
    error=one_thread();
    if (error) return error;
    struct hui_root_grant grant={0}; request_init(&grant.request,sizeof(grant)); grant.epoch=info.epoch;
    error=call_ioctl(client,HUI_ROOT_IOC_GRANT_SELF,&grant);
    if (error) {
        env->reason=error==-EOPNOTSUPP ? "kernel_execution_unsupported" : "kernel_grant_refused";
        return error;
    }
    env->reason="credential_verification_failed";
    error=hui_root_read_credentials(c);
    if (error) return error;
    error=hui_root_verify_root_credentials(c);
    if (error) return error;
    return hui_root_check_environment(env);
}
