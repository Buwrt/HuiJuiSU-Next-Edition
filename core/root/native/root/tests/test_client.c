/* SPDX-License-Identifier: GPL-2.0-only
 * Mock transport only: never opens a device, loads a module or requests root.
 */
#include "../hui_root_client.h"
#include <errno.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>

static int variant, failures, checks, request_bad;
static unsigned int response_allowed;
static int zero(const void *data, size_t size)
{
    const unsigned char *p = data;
    for (size_t n = 0; n < size; ++n) if (p[n]) return 0;
    return 1;
}
static void check(const char *name, int okay)
{
    ++checks;
    if (!okay) { ++failures; printf("FAIL %s\n", name); }
}
int __wrap_ioctl(int fd, unsigned long operation, ...)
{
    va_list ap;
    va_start(ap, operation);
    void *payload = va_arg(ap, void *);
    va_end(ap);
    if (fd != 42) { errno = EBADF; return -1; }
    if (variant == 99) { errno = EACCES; return -1; }
    if (operation == HUI_ROOT_IOC_GET_INFO) {
        struct hui_root_info *info = payload;
        if (info->request.abi_version != HUI_ROOT_ABI_VERSION ||
            info->request.struct_size != sizeof(*info) || info->request.flags ||
            info->request.reserved || !zero((char *)info + sizeof(info->request),
                                            sizeof(*info) - sizeof(info->request))) request_bad = 1;
        memset(info, 0, sizeof(*info));
        info->request.abi_version = HUI_ROOT_ABI_VERSION;
        info->request.struct_size = sizeof(*info);
        info->magic = HUI_ROOT_IDENTITY_MAGIC;
        info->state_flags = HUI_ROOT_STATE_DEVELOPMENT | HUI_ROOT_STATE_ANDROID_CONFINEMENT_UNSUPPORTED;
        info->max_policies = HUI_ROOT_MAX_POLICIES;
        strcpy(info->backend_id, "hui-root-dev");
        strcpy(info->build_id, "hui-root-dev-abi2");
        if (variant >= 20 && variant <= 29) {
            info->state_flags |= HUI_ROOT_STATE_BOUND | HUI_ROOT_STATE_CALLER_MANAGER;
            info->manager_uid = 10000;
            info->epoch = 7;
            memset(info->manager_signer_sha256, 0x31, sizeof(info->manager_signer_sha256));
        }
        switch (variant) {
        case 1: info->request.abi_version++; break;
        case 2: info->request.struct_size--; break;
        case 3: info->request.flags = 1; break;
        case 4: info->request.reserved = 1; break;
        case 5: info->magic++; break;
        case 6: info->state_flags |= 0x80000000U; break;
        case 7: info->reserved_info = 1; break;
        case 8: info->reserved[3] = 1; break;
        case 9: info->backend_id[0] = 'x'; break;
        case 10: info->build_id[0] = 'x'; break;
        case 11: info->max_policies++; break;
        case 12: info->policy_count = HUI_ROOT_MAX_POLICIES + 1; break;
        case 13: info->epoch = 7; break;
        case 14: info->manager_uid = 10000; break;
        case 15: info->policy_count = 1; break;
        case 16: info->state_flags |= HUI_ROOT_STATE_CALLER_MANAGER; break;
        case 17: info->manager_signer_sha256[31] = 1; break;
        case 21: info->epoch = 0; break;
        case 22: info->manager_uid = HUI_ROOT_UID_MIN - 1; break;
        case 23: info->manager_uid = HUI_ROOT_UID_MAX + 1U; break;
        case 24: memset(info->manager_signer_sha256, 0, sizeof(info->manager_signer_sha256)); break;
        }
        return 0;
    }
    if (operation == HUI_ROOT_IOC_GET_POLICY) {
        struct hui_root_policy *policy = payload;
        if (policy->request.abi_version != HUI_ROOT_ABI_VERSION ||
            policy->request.struct_size != sizeof(*policy) ||
            policy->request.flags || policy->request.reserved || policy->epoch != 7 ||
            policy->uid != 10001 || policy->allowed || !zero(policy->reserved,sizeof(policy->reserved)))
            request_bad = 1;
        policy->allowed = response_allowed;
        switch (variant) {
        case 1: policy->request.abi_version++; break;
        case 2: policy->request.struct_size--; break;
        case 3: policy->request.flags = 1; break;
        case 4: policy->request.reserved = 1; break;
        case 5: policy->epoch++; break;
        case 6: policy->uid++; break;
        case 7: policy->allowed = 2; break;
        case 8: policy->reserved[0] = 1; break;
        case 9: policy->reserved[3] = 1; break;
        }
        return 0;
    }
    errno = ENOTTY;
    return -1;
}
int main(void)
{
    struct hui_root_policy request;
    memset(&request, 0xff, sizeof(request));
    hui_root_request_init(&request, sizeof(request));
    check("request abi", request.request.abi_version == HUI_ROOT_ABI_VERSION);
    check("request size", request.request.struct_size == sizeof(request));
    check("request payload cleared", zero((char *)&request + sizeof(request.request),
                                         sizeof(request) - sizeof(request.request)));
    struct hui_root_info info;
    variant = 0;
    check("unbound info accepted", hui_root_read_info(42, &info) == 0);
    variant = 20;
    check("bound info accepted", hui_root_read_info(42, &info) == 0);
    for (variant = 1; variant <= 17; ++variant)
        check("malformed unbound info rejected", hui_root_read_info(42, &info) == -EPROTO);
    for (variant = 21; variant <= 24; ++variant)
        check("malformed bound info rejected", hui_root_read_info(42, &info) == -EPROTO);
    variant = 99;
    check("info errno preserved", hui_root_read_info(42, &info) == -EACCES);
    for (response_allowed = 0; response_allowed <= 1; ++response_allowed) {
        variant = 0;
        __u32 allowed = 42;
        check("valid policy accepted", hui_root_read_policy(42, 7, 10001, &allowed) == 0 &&
                                      allowed == response_allowed);
        for (variant = 1; variant <= 9; ++variant) {
            allowed = 42;
            check("malformed policy rejected without output", hui_root_read_policy(42,7,10001,&allowed) == -EPROTO &&
                                                          allowed == 42);
        }
    }
    variant = 99;
    __u32 allowed = 42;
    check("policy errno preserved", hui_root_read_policy(42,7,10001,&allowed) == -EACCES && allowed == 42);
    check("outgoing requests valid and zero-filled", !request_bad);
    printf("HUI_NATIVE_CLIENT_RESULT checks=%d failures=%d\n", checks, failures);
    return failures ? 1 : 0;
}
