/* SPDX-License-Identifier: GPL-2.0-only */
#ifndef HUI_ROOT_CLIENT_H
#define HUI_ROOT_CLIENT_H
#include <stdint.h>
#include "../../uapi/hui_root.h"
#ifdef __cplusplus
extern "C" {
#endif
struct hui_root_client { int fd; };
struct hui_root_environment { int seccomp_mode, no_new_privs, selinux_active; const char *reason; };
struct hui_root_credentials {
    uint32_t uid, euid, suid, gid, egid, sgid;
    int group_count;
    uint32_t first_group, last_cap;
    uint64_t effective, permitted, inheritable, bounding, ambient;
};
/* Return 0 or negative errno. Initialize client.fd=-1. from_fd duplicates with
 * CLOEXEC and leaves ownership of the original descriptor to its caller.
 * Query and policy functions never elevate. No Android APK/broker integration.
 */
int hui_root_client_open(struct hui_root_client *client);
int hui_root_client_from_fd(struct hui_root_client *client, int fd);
void hui_root_client_close(struct hui_root_client *client);
int hui_root_query(struct hui_root_client *client, struct hui_root_info *info);
int hui_root_get_policy(struct hui_root_client *client, uint32_t uid, struct hui_root_policy *policy);
int hui_root_set_policy(struct hui_root_client *client, uint32_t uid, uint32_t allowed);
int hui_root_check_environment(struct hui_root_environment *environment);
int hui_root_read_credentials(struct hui_root_credentials *credentials);
int hui_root_verify_root_credentials(const struct hui_root_credentials *credentials);
/* Only for a dedicated single-threaded native helper; never an ART/JVM host. */
int hui_root_grant_self(struct hui_root_client *client, struct hui_root_environment *environment,
                        struct hui_root_credentials *credentials);
#ifdef __cplusplus
}
#endif
#endif
