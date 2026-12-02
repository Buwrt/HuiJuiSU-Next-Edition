/* SPDX-License-Identifier: GPL-2.0-only */
#ifndef HUI_ROOT_CLIENT_H
#define HUI_ROOT_CLIENT_H
#include <stddef.h>
#include "../../uapi/hui_root.h"
#ifdef __cplusplus
extern "C" {
#endif
/* Functions return 0/descriptor on success, or negative errno on failure. */
void hui_root_request_init(void *request, size_t size);
int hui_root_open(void);
int hui_root_read_info(int fd, struct hui_root_info *info);
int hui_root_read_policy(int fd, __u64 epoch, __u32 uid, __u32 *allowed);
int hui_root_write_policy(int fd, __u64 epoch, __u32 uid, __u32 allowed);
int hui_root_bootstrap_manager(int fd, __u32 uid, __u64 epoch, const unsigned char signer[HUI_ROOT_SIGNER_BYTES]);
int hui_root_grant_current(int fd, __u64 epoch);
const char *hui_root_error_detail(int error);
#ifdef __cplusplus
}
#endif
#endif
