/* SPDX-License-Identifier: GPL-2.0-only
 * HUI's own development ABI. epoch is a generation tag, not authentication.
 * Trusted bootstrap must verify the APK signer before binding a manager UID.
 */
#ifndef HUI_ROOT_UAPI_H
#define HUI_ROOT_UAPI_H
#include <linux/ioctl.h>
#include <linux/types.h>
#define HUI_ROOT_ABI_VERSION 2U
#define HUI_ROOT_IDENTITY_MAGIC 0x48554932U
#define HUI_ROOT_MAX_POLICIES 128U
#define HUI_ROOT_UID_MIN 10000U
#define HUI_ROOT_UID_MAX 2147483647U
#define HUI_ROOT_SIGNER_BYTES 32U
#define HUI_ROOT_STATE_BOUND (1U << 0)
#define HUI_ROOT_STATE_CALLER_MANAGER (1U << 1)
#define HUI_ROOT_STATE_DEVELOPMENT (1U << 2)
#define HUI_ROOT_STATE_ANDROID_CONFINEMENT_UNSUPPORTED (1U << 3)
struct hui_root_request {
    __u32 abi_version;
    __u32 struct_size;
    __u32 flags;
    __u32 reserved;
};
/* GET_INFO is read-only. All request flags/reserved fields must be zero. */
struct hui_root_info {
    struct hui_root_request request;
    __u32 magic;
    __u32 state_flags;
    __u32 manager_uid;
    __u32 policy_count;
    __aligned_u64 epoch;
    __u8 manager_signer_sha256[HUI_ROOT_SIGNER_BYTES];
    __u32 max_policies;
    __u32 reserved_info;
    char backend_id[32];
    char build_id[32];
    __u32 reserved[4];
};
/* Initial-userns uid0 + CAP_SYS_ADMIN; one successful bind per module life. */
struct hui_root_bootstrap {
    struct hui_root_request request;
    __u32 manager_uid;
    __u32 reserved_uid;
    __aligned_u64 epoch;
    __u8 manager_signer_sha256[HUI_ROOT_SIGNER_BYTES];
    __u32 reserved[2];
};
/* Manager real+effective full UID only. Missing UID is denied.
 * SET allowed=0 revokes; GET requires input allowed=0.
 */
struct hui_root_policy {
    struct hui_root_request request;
    __aligned_u64 epoch;
    __u32 uid;
    __u32 allowed;
    __u32 reserved[4];
};
/* No target UID: current single-threaded, explicitly authorized helper only.
 * Active SELinux, seccomp or no_new_privs is unsupported and refused.
 */
struct hui_root_grant {
    struct hui_root_request request;
    __aligned_u64 epoch;
    __u32 reserved[4];
};
#define HUI_ROOT_IOC_GET_INFO _IOWR('H', 0x60, struct hui_root_info)
#define HUI_ROOT_IOC_BOOTSTRAP _IOW('H', 0x61, struct hui_root_bootstrap)
#define HUI_ROOT_IOC_GET_POLICY _IOWR('H', 0x62, struct hui_root_policy)
#define HUI_ROOT_IOC_SET_POLICY _IOW('H', 0x63, struct hui_root_policy)
#define HUI_ROOT_IOC_GRANT_SELF _IOW('H', 0x64, struct hui_root_grant)
#endif
