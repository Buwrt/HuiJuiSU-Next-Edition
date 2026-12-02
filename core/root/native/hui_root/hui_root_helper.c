/* SPDX-License-Identifier: GPL-2.0-only */
#define _GNU_SOURCE
#include "hui_root_client.h"
#include <dirent.h>
#include <errno.h>
#include <inttypes.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

static void json_string(FILE *out,const char *text) {
    fputc('"',out);
    for (const unsigned char *p=(const unsigned char *)text;*p;++p) {
        if (*p=='"' || *p=='\\') { fputc('\\',out); fputc(*p,out); }
        else if (*p<0x20) fprintf(out,"\\u%04x",(unsigned int)*p);
        else fputc(*p,out);
    }
    fputc('"',out);
}
static int failure(const char *stage,int error,int mutation_possible) {
    int number=error<0 ? -error : error;
    if (!number) number=EIO;
    fputs("{\"ok\":false,\"stage\":",stderr); json_string(stderr,stage);
    fprintf(stderr,",\"errno\":%d,\"message\":",number); json_string(stderr,strerror(number));
    fprintf(stderr,",\"mutation_may_have_applied\":%s,\"android_ready\":false}\n",mutation_possible ? "true" : "false");
    if (number==EPERM || number==EACCES) return 4;
    if (number==EOPNOTSUPP) return 5;
    if (number==EINVAL || number==E2BIG) return 2;
    return 3;
}
static int parse_u32(const char *text,uint32_t low,uint32_t high,uint32_t *out) {
    if (!text || !*text || !out) return -EINVAL;
    uint64_t value=0;
    for (const char *p=text;*p;++p) {
        if (*p<'0' || *p>'9') return -EINVAL;
        value=value*UINT64_C(10)+(unsigned int)(*p-'0');
        if (value>high) return -EINVAL;
    }
    if (value<low) return -EINVAL;
    *out=(uint32_t)value; return 0;
}
static void credentials_json(FILE *out,const struct hui_root_credentials *c) {
    fprintf(out,"\"uid\":%" PRIu32 ",\"euid\":%" PRIu32 ",\"suid\":%" PRIu32
        ",\"gid\":%" PRIu32 ",\"egid\":%" PRIu32 ",\"sgid\":%" PRIu32
        ",\"group_count\":%d,\"first_group\":%" PRIu32 ",\"last_cap\":%" PRIu32
        ",\"cap_effective\":\"%016" PRIx64 "\",\"cap_permitted\":\"%016" PRIx64
        "\",\"cap_inheritable\":\"%016" PRIx64 "\",\"cap_bounding\":\"%016" PRIx64
        "\",\"cap_ambient\":\"%016" PRIx64 "\"",c->uid,c->euid,c->suid,c->gid,c->egid,c->sgid,
        c->group_count,c->first_group,c->last_cap,c->effective,c->permitted,c->inheritable,c->bounding,c->ambient);
}
static int show_info(struct hui_root_client *client,const char *command) {
    struct hui_root_info info;
    int error=hui_root_query(client,&info);
    if (error) return failure("query",error,0);
    struct hui_root_environment env;
    int environment_error=hui_root_check_environment(&env);
    fputs("{\"ok\":true,\"command\":",stdout); json_string(stdout,command);
    printf(",\"abi_version\":%u,\"identity_magic\":%u,\"state_flags\":%u,\"manager_uid\":%u,"
        "\"policy_count\":%u,\"max_policies\":%u,\"epoch\":%" PRIu64 ",\"caller_uid\":%u,\"caller_euid\":%u,"
        "\"bound\":%s,\"caller_manager\":%s,\"development\":%s,\"android_ready\":false,\"backend_id\":",
        info.request.abi_version,info.magic,info.state_flags,info.manager_uid,info.policy_count,info.max_policies,
        (uint64_t)info.epoch,(unsigned int)getuid(),(unsigned int)geteuid(),
        (info.state_flags & HUI_ROOT_STATE_BOUND) ? "true" : "false",
        (info.state_flags & HUI_ROOT_STATE_CALLER_MANAGER) ? "true" : "false",
        (info.state_flags & HUI_ROOT_STATE_DEVELOPMENT) ? "true" : "false");
    json_string(stdout,info.backend_id); fputs(",\"build_id\":",stdout); json_string(stdout,info.build_id);
    fputs(",\"manager_signer_recorded_sha256\":\"",stdout);
    for (size_t i=0;i<sizeof(info.manager_signer_sha256);++i) printf("%02x",info.manager_signer_sha256[i]);
    printf("\",\"apk_signer_verified_by_client\":false,\"confinement_supported\":%s,\"confinement_reason\":",
        environment_error ? "false" : "true"); json_string(stdout,env.reason);
    printf(",\"seccomp_mode\":%d,\"no_new_privs\":%d,\"selinux_active\":%d,\"persistence\":\"module-lifetime-only\"}\n",
        env.seccomp_mode,env.no_new_privs,env.selinux_active);
    return 0;
}
static int close_extra_fds(void) {
#ifdef SYS_close_range
    if (syscall(SYS_close_range,3U,~0U,0U)==0) return 0;
#endif
    DIR *dir=opendir("/proc/self/fd");
    if (!dir) return -errno;
    int directory_fd=dirfd(dir),error=0;
    struct dirent *entry; errno=0;
    while ((entry=readdir(dir))) {
        if (entry->d_name[0]=='.') continue;
        uint32_t fd;
        if (parse_u32(entry->d_name,0,INT_MAX,&fd)) { error=-EPROTO; break; }
        if (fd>2 && (int)fd!=directory_fd) close((int)fd);
        errno=0;
    }
    if (!error && errno) error=-errno;
    closedir(dir); return error;
}
static int grant_exec(struct hui_root_client *client,int argc,char **argv) {
    if (argc<1 || argc>128 || argv[0][0]!='/') return failure("exec_arguments",-EINVAL,0);
    size_t total=0;
    for (int i=0;i<argc;++i) {
        size_t length=strnlen(argv[i],65537);
        if (length>=65536 || total>65536-length-1) return failure("exec_arguments",-E2BIG,0);
        total+=length+1;
    }
    struct hui_root_environment env={-1,-1,-1,"not_checked"};
    struct hui_root_credentials credentials;
    int error=hui_root_grant_self(client,&env,&credentials);
    if (error) {
        if (error==-EOPNOTSUPP) {
            fputs("{\"event\":\"grant_unsupported\",\"reason\":",stderr);
            json_string(stderr,env.reason); fputs(",\"android_ready\":false}\n",stderr);
        }
        return failure("grant_or_credential_verification",error,0);
    }
    /* Only this dedicated, single-threaded native helper gained credentials. */
    hui_root_client_close(client);
    error=close_extra_fds();
    if (error) return failure("close_inherited_fds",error,0);
    if (clearenv()<0 || setenv("PATH","/system/bin:/system/xbin:/usr/sbin:/usr/bin:/sbin:/bin",1)<0 ||
        setenv("HOME","/",1)<0 || setenv("LANG","C",1)<0 || chdir("/")<0) return failure("exec_environment",-errno,0);
    umask(077);
    fprintf(stderr,"{\"ok\":true,\"event\":\"grant_verified\",\"pid\":%ld,",(long)getpid());
    credentials_json(stderr,&credentials); fputs(",\"android_ready\":false}\n",stderr);
    fflush(NULL); execv(argv[0],argv);
    error=errno; failure("exec",-error,0); return error==ENOENT ? 127 : 126;
}
static void usage(void) {
    fputs("HUI Linux development helper; no Android broker or APK signer verification.\n"
        "Usage: hui-root-helper [--fd=N] info|state\n"
        "       hui-root-helper [--fd=N] policy-get UID\n"
        "       hui-root-helper [--fd=N] policy-set UID allow|deny\n"
        "       hui-root-helper [--fd=N] policy-revoke UID\n"
        "       hui-root-helper [--fd=N] grant-exec -- /absolute/program [args...]\n"
        "The device is root-only. Ordinary UIDs require a trusted inherited FD.\n",stderr);
}
int main(int argc,char **argv) {
    int index=1,inherited=-1;
    if (argc==2 && !strcmp(argv[1],"--help")) { usage(); return 0; }
    if (index<argc && !strncmp(argv[index],"--fd=",5)) {
        uint32_t parsed;
        if (parse_u32(argv[index]+5,3,INT_MAX,&parsed)) return failure("fd_argument",-EINVAL,0);
        inherited=(int)parsed; ++index;
    }
    if (index>=argc) { usage(); return 2; }
    const char *command=argv[index++]; int remaining=argc-index;
    int query=!strcmp(command,"info") || !strcmp(command,"state");
    int get=!strcmp(command,"policy-get"),set=!strcmp(command,"policy-set");
    int revoke=!strcmp(command,"policy-revoke"),execute=!strcmp(command,"grant-exec");
    uint32_t uid=0,allowed=0;
    if ((query && remaining) || ((get || revoke) && remaining!=1) || (set && remaining!=2) ||
        (execute && (remaining<2 || strcmp(argv[index],"--") || argv[index+1][0]!='/')) ||
        !(query || get || set || revoke || execute)) { usage(); return failure("arguments",-EINVAL,0); }
    if ((get || set || revoke) && parse_u32(argv[index],HUI_ROOT_UID_MIN,HUI_ROOT_UID_MAX,&uid)) return failure("uid_argument",-EINVAL,0);
    if (set) {
        if (!strcmp(argv[index+1],"allow")) allowed=1;
        else if (strcmp(argv[index+1],"deny")) return failure("policy_argument",-EINVAL,0);
    }
    struct hui_root_client client={.fd=-1};
    int error=inherited>=0 ? hui_root_client_from_fd(&client,inherited) : hui_root_client_open(&client);
    if (error) return failure("transport_or_identity",error,0);
    if (inherited>=0) close(inherited);
    int result;
    if (query) result=show_info(&client,command);
    else if (execute) result=grant_exec(&client,remaining-1,argv+index+1);
    else {
        int mutation=set || revoke;
        if (mutation && (error=hui_root_set_policy(&client,uid,allowed))) {
            result=failure("policy_write",error,error!=-EPERM && error!=-EACCES && error!=-EINVAL);
        } else {
            struct hui_root_policy policy;
            error=hui_root_get_policy(&client,uid,&policy);
            if (error) result=failure(mutation ? "policy_readback" : "policy_read",error,mutation);
            else if (mutation && policy.allowed!=allowed) result=failure("policy_readback_mismatch",-EIO,1);
            else {
                fputs("{\"ok\":true,\"command\":",stdout); json_string(stdout,command);
                printf(",\"uid\":%u,\"allowed\":%s,\"epoch\":%" PRIu64 ",\"readback_confirmed\":true,"
                    "\"android_ready\":false,\"persistence\":\"module-lifetime-only\"}\n",
                    uid,policy.allowed ? "true" : "false",(uint64_t)policy.epoch); result=0;
            }
        }
    }
    hui_root_client_close(&client); return result;
}
