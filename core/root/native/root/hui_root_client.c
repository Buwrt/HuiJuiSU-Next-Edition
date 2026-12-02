/* SPDX-License-Identifier: GPL-2.0-only */
#define _GNU_SOURCE
#include "hui_root_client.h"
#include <errno.h>
#include <fcntl.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>

void hui_root_request_init(void *request, size_t size)
{
    struct hui_root_request *header = request;
    memset(request, 0, size);
    header->abi_version = HUI_ROOT_ABI_VERSION;
    header->struct_size = size;
}

int hui_root_open(void)
{
    struct stat st;
    int fd = open("/dev/hui_root", O_RDWR | O_CLOEXEC | O_NOFOLLOW);
    if (fd < 0) return -errno;
    if (fstat(fd, &st) < 0) {
        int error = errno;
        close(fd);
        return -error;
    }
    if (!S_ISCHR(st.st_mode)) { close(fd); return -ENODEV; }
    return fd;
}

static int hui_bytes_zero(const void *data, size_t size)
{
    const unsigned char *bytes = data;
    for (size_t i = 0; i < size; ++i)
        if (bytes[i]) return 0;
    return 1;
}

int hui_root_read_info(int fd, struct hui_root_info *info)
{
    unsigned int known = HUI_ROOT_STATE_BOUND | HUI_ROOT_STATE_CALLER_MANAGER |
            HUI_ROOT_STATE_DEVELOPMENT | HUI_ROOT_STATE_ANDROID_CONFINEMENT_UNSUPPORTED;
    hui_root_request_init(info, sizeof(*info));
    if (ioctl(fd, HUI_ROOT_IOC_GET_INFO, info) < 0) return -errno;
    if (info->request.abi_version != HUI_ROOT_ABI_VERSION ||
        info->request.struct_size != sizeof(*info) || info->request.flags ||
        info->request.reserved || info->magic != HUI_ROOT_IDENTITY_MAGIC ||
        info->state_flags & ~known || info->reserved_info ||
        !hui_bytes_zero(info->reserved, sizeof(info->reserved)) ||
        memcmp(info->backend_id, "hui-root-dev", sizeof("hui-root-dev")) ||
        memcmp(info->build_id, "hui-root-dev-abi2", sizeof("hui-root-dev-abi2")) ||
        info->max_policies != HUI_ROOT_MAX_POLICIES ||
        info->policy_count > info->max_policies)
        return -EPROTO;
    if (info->state_flags & HUI_ROOT_STATE_BOUND) {
        if (!info->epoch || info->manager_uid < HUI_ROOT_UID_MIN ||
            info->manager_uid > HUI_ROOT_UID_MAX ||
            hui_bytes_zero(info->manager_signer_sha256, sizeof(info->manager_signer_sha256)))
            return -EPROTO;
    } else if (info->epoch || info->manager_uid || info->policy_count ||
               info->state_flags & HUI_ROOT_STATE_CALLER_MANAGER ||
               !hui_bytes_zero(info->manager_signer_sha256, sizeof(info->manager_signer_sha256)))
        return -EPROTO;
    return 0;
}

int hui_root_read_policy(int fd, __u64 epoch, __u32 uid, __u32 *allowed)
{
    struct hui_root_policy request;
    hui_root_request_init(&request, sizeof(request));
    request.epoch = epoch;
    request.uid = uid;
    if (ioctl(fd, HUI_ROOT_IOC_GET_POLICY, &request) < 0) return -errno;
    if (request.request.abi_version != HUI_ROOT_ABI_VERSION ||
        request.request.struct_size != sizeof(request) ||
        request.request.flags || request.request.reserved ||
        request.epoch != epoch || request.uid != uid || request.allowed > 1 ||
        !hui_bytes_zero(request.reserved, sizeof(request.reserved))) return -EPROTO;
    *allowed = request.allowed;
    return 0;
}

int hui_root_write_policy(int fd, __u64 epoch, __u32 uid, __u32 allowed)
{
    struct hui_root_policy request;
    hui_root_request_init(&request, sizeof(request));
    request.epoch = epoch; request.uid = uid; request.allowed = allowed;
    if (ioctl(fd, HUI_ROOT_IOC_SET_POLICY, &request) < 0) return -errno;
    return 0;
}

int hui_root_bootstrap_manager(int fd, __u32 uid, __u64 epoch, const unsigned char signer[HUI_ROOT_SIGNER_BYTES])
{
    struct hui_root_bootstrap request;
    hui_root_request_init(&request, sizeof(request));
    request.manager_uid = uid; request.epoch = epoch;
    memcpy(request.manager_signer_sha256, signer, HUI_ROOT_SIGNER_BYTES);
    if (ioctl(fd, HUI_ROOT_IOC_BOOTSTRAP, &request) < 0) return -errno;
    return 0;
}

int hui_root_grant_current(int fd, __u64 epoch)
{
    struct hui_root_grant request;
    hui_root_request_init(&request, sizeof(request));
    request.epoch = epoch;
    if (ioctl(fd, HUI_ROOT_IOC_GRANT_SELF, &request) < 0) return -errno;
    return 0;
}

const char *hui_root_error_detail(int error)
{
    switch (error < 0 ? -error : error) {
    case EOPNOTSUPP: return "development backend refuses active SELinux, seccomp or no_new_privs";
    case EBUSY: return "grant requires an isolated single-threaded helper";
    case EPERM: return "caller is not authorized; policy defaults to deny";
    case ESTALE: return "stale manager epoch; query the current backend again";
    case EALREADY: return "manager bootstrap is already sealed for this module lifetime";
    case EPROTO: return "backend identity or ABI response does not match HUI";
    case ENOENT: case ENODEV: return "HUI Root development device is unavailable";
    default: return strerror(error < 0 ? -error : error);
    }
}
