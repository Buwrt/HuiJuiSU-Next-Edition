// SPDX-License-Identifier: GPL-2.0-only
/* HUI's development Root backend. This is an independent ioctl protocol,
 * not KernelSU/SukiSU dispatch or an Android confinement implementation.
 *
 * Bootstrap is a trust boundary: an already privileged installer must verify
 * the APK signer and full UID before the one-shot bind. The signer digest is
 * recorded as provenance only, not treated as proof supplied by an app.
 */
#include <linux/capability.h>
#include <linux/compat.h>
#include <linux/cred.h>
#include <linux/errno.h>
#include <linux/fs.h>
#include <linux/init_task.h>
#include <linux/miscdevice.h>
#include <linux/mm.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/sched.h>
#include <linux/sched/signal.h>
#include <linux/seccomp.h>
#include <linux/security.h>
#include <linux/string.h>
#include <linux/uaccess.h>
#include <linux/user_namespace.h>
#include <linux/version.h>
#include "hui_root.h"
#include "hui_root_uapi.h"

static DEFINE_MUTEX(hui_root_lock);
static bool hui_root_bound;
static u32 hui_manager_uid;
static u64 hui_epoch;
static u8 hui_signer[HUI_ROOT_SIGNER_BYTES];
static u32 hui_allowed[HUI_ROOT_MAX_POLICIES];
static u32 hui_allowed_count;

static bool hui_bytes_zero(const void *data, size_t count)
{
    const u8 *p = data;
    size_t i;
    for (i = 0; i < count; ++i)
        if (p[i])
            return false;
    return true;
}

static bool hui_uid_valid(u32 uid)
{
    return uid >= HUI_ROOT_UID_MIN && uid <= HUI_ROOT_UID_MAX;
}

/* Revalidate the current caller on every ioctl. Neither an inherited descriptor
 * nor credentials saved at open() can confer manager/grant authority.
 * This backend deliberately rejects noninitial user namespaces.
 */
static bool hui_same_uid(u32 uid)
{
    const struct cred *cred = current_cred();
    return cred->user_ns == &init_user_ns &&
           __kuid_val(cred->uid) == uid &&
           __kuid_val(cred->euid) == uid &&
           __kuid_val(cred->fsuid) == uid;
}

static bool hui_is_manager(void)
{
    return hui_root_bound && hui_same_uid(hui_manager_uid);
}

static int hui_policy_index(u32 uid)
{
    u32 i;
    for (i = 0; i < hui_allowed_count; ++i)
        if (hui_allowed[i] == uid)
            return (int)i;
    return -1;
}

static int hui_copy_request(void *to, const void __user *from, size_t size)
{
    struct hui_root_request *header = to;
    if (copy_from_user(to, from, size))
        return -EFAULT;
    if (header->abi_version != HUI_ROOT_ABI_VERSION)
        return -EPROTONOSUPPORT;
    if (header->struct_size != size || header->flags || header->reserved)
        return -EINVAL;
    return 0;
}

static long hui_get_info(void __user *arg)
{
    struct hui_root_info info;
    int result = hui_copy_request(&info, arg, sizeof(info));
    if (result)
        return result;
    if (info.reserved_info || !hui_bytes_zero(info.reserved, sizeof(info.reserved)))
        return -EINVAL;
    memset(&info, 0, sizeof(info));
    info.request.abi_version = HUI_ROOT_ABI_VERSION;
    info.request.struct_size = sizeof(info);
    info.magic = HUI_ROOT_IDENTITY_MAGIC;
    info.state_flags = HUI_ROOT_STATE_DEVELOPMENT |
                      HUI_ROOT_STATE_ANDROID_CONFINEMENT_UNSUPPORTED;
    info.max_policies = HUI_ROOT_MAX_POLICIES;
    strscpy(info.backend_id, "hui-root-dev", sizeof(info.backend_id));
    strscpy(info.build_id, "hui-root-dev-abi2", sizeof(info.build_id));
    mutex_lock(&hui_root_lock);
    if (hui_root_bound) {
        info.state_flags |= HUI_ROOT_STATE_BOUND;
        if (hui_is_manager())
            info.state_flags |= HUI_ROOT_STATE_CALLER_MANAGER;
        info.manager_uid = hui_manager_uid;
        info.policy_count = hui_allowed_count;
        info.epoch = hui_epoch;
        memcpy(info.manager_signer_sha256, hui_signer, sizeof(hui_signer));
    }
    mutex_unlock(&hui_root_lock);
    return copy_to_user(arg, &info, sizeof(info)) ? -EFAULT : 0;
}

static long hui_bootstrap(void __user *arg)
{
    struct hui_root_bootstrap request;
    int result = hui_copy_request(&request, arg, sizeof(request));
    if (result)
        return result;
    if (request.reserved_uid || !hui_bytes_zero(request.reserved, sizeof(request.reserved)) ||
        !hui_uid_valid(request.manager_uid) || !request.epoch ||
        hui_bytes_zero(request.manager_signer_sha256, sizeof(request.manager_signer_sha256)))
        return -EINVAL;
    if (!hui_same_uid(0) || !ns_capable(&init_user_ns, CAP_SYS_ADMIN))
        return -EPERM;
    mutex_lock(&hui_root_lock);
    if (hui_root_bound) {
        result = -EALREADY;
    } else {
        hui_manager_uid = request.manager_uid;
        hui_epoch = request.epoch;
        memcpy(hui_signer, request.manager_signer_sha256, sizeof(hui_signer));
        hui_root_bound = true;
        result = 0;
    }
    mutex_unlock(&hui_root_lock);
    return result;
}

static long hui_policy(void __user *arg, bool set)
{
    struct hui_root_policy request;
    int index, result = hui_copy_request(&request, arg, sizeof(request));
    if (result)
        return result;
    if (!hui_uid_valid(request.uid) || request.allowed > 1 ||
        (!set && request.allowed) || !hui_bytes_zero(request.reserved, sizeof(request.reserved)))
        return -EINVAL;
    mutex_lock(&hui_root_lock);
    if (!hui_is_manager()) {
        result = -EPERM;
        goto out;
    }
    if (request.epoch != hui_epoch) {
        result = -ESTALE;
        goto out;
    }
    index = hui_policy_index(request.uid);
    if (!set) {
        request.allowed = index >= 0;
        result = 0;
    } else if (!request.allowed) {
        if (index >= 0) {
            --hui_allowed_count;
            hui_allowed[index] = hui_allowed[hui_allowed_count];
            hui_allowed[hui_allowed_count] = 0;
        }
        result = 0;
    } else if (index >= 0) {
        result = 0;
    } else if (hui_allowed_count == HUI_ROOT_MAX_POLICIES) {
        result = -ENOSPC;
    } else {
        hui_allowed[hui_allowed_count++] = request.uid;
        result = 0;
    }
out:
    mutex_unlock(&hui_root_lock);
    if (!result && !set && copy_to_user(arg, &request, sizeof(request)))
        return -EFAULT;
    return result;
}

static int hui_confinement_supported(void)
{
    /* A separate exec helper is required: never rewrite a multi-threaded ART
     * process. Reject shared-mm helpers (including vfork) as well.
     */
    if (READ_ONCE(current->signal->nr_threads) != 1 || !current->mm ||
        atomic_read(&current->mm->mm_users) != 1)
        return -EBUSY;
    if (current_cred() != current_real_cred())
        return -EBUSY;
    if (task_no_new_privs(current))
        return -EOPNOTSUPP;
#ifdef CONFIG_SECCOMP
    if (READ_ONCE(current->seccomp.mode) != SECCOMP_MODE_DISABLED)
        return -EOPNOTSUPP;
#endif
    /* Even permissive SELinux has task labels and exec transitions. Do not
     * silently return uid0 while leaving a confined Android process unusable,
     * and do not transplant init/kernel SELinux credentials into such a task.
     * The hook lookup uses an exported, version-stable LSM interface.
     */
    if (security_ismaclabel("selinux"))
        return -EOPNOTSUPP;
    return 0;
}

static long hui_grant(void __user *arg)
{
    struct hui_root_grant request;
    struct cred *root;
    u32 uid;
    int result = hui_copy_request(&request, arg, sizeof(request));
    if (result)
        return result;
    if (!hui_bytes_zero(request.reserved, sizeof(request.reserved)))
        return -EINVAL;
    mutex_lock(&hui_root_lock);
    uid = __kuid_val(current_uid());
    if (!hui_root_bound || !hui_uid_valid(uid) || !hui_same_uid(uid) ||
        hui_policy_index(uid) < 0) {
        result = -EPERM;
        goto out;
    }
    if (request.epoch != hui_epoch) {
        result = -ESTALE;
        goto out;
    }
    result = hui_confinement_supported();
    if (result)
        goto out;
    /* init_task supplies consistent uid/gid, user/userns, supplementary groups,
     * key and per-user process accounting. prepare_kernel_cred/commit_creds
     * own the references; no task fields or LSM/seccomp filters are patched.
     * NULL is intentionally never passed (new kernels reject it).
     */
    root = prepare_kernel_cred(&init_task);
    if (!root) {
        result = -ENOMEM;
        goto out;
    }
    /* prepare_kernel_cred clones the initial kernel task. Check assumptions
     * rather than reporting success with an unexpectedly incomplete identity.
     */
    if (root->user_ns != &init_user_ns ||
        !uid_eq(root->uid, GLOBAL_ROOT_UID) || !uid_eq(root->euid, GLOBAL_ROOT_UID) ||
        !uid_eq(root->suid, GLOBAL_ROOT_UID) || !uid_eq(root->fsuid, GLOBAL_ROOT_UID) ||
        !gid_eq(root->gid, GLOBAL_ROOT_GID) || !gid_eq(root->egid, GLOBAL_ROOT_GID) ||
        !gid_eq(root->sgid, GLOBAL_ROOT_GID) || !gid_eq(root->fsgid, GLOBAL_ROOT_GID)) {
        abort_creds(root);
        result = -EOPNOTSUPP;
        goto out;
    }
    result = commit_creds(root);
out:
    /* This lock also linearizes grant versus revoke. A revocation prevents
     * future grants; it cannot retract credentials of already granted tasks.
     */
    mutex_unlock(&hui_root_lock);
    return result;
}

static long hui_root_ioctl(struct file *file, unsigned int command, unsigned long arg)
{
    void __user *request = (void __user *)arg;
    switch (command) {
    case HUI_ROOT_IOC_GET_INFO:
        return hui_get_info(request);
    case HUI_ROOT_IOC_BOOTSTRAP:
        return hui_bootstrap(request);
    case HUI_ROOT_IOC_GET_POLICY:
        return hui_policy(request, false);
    case HUI_ROOT_IOC_SET_POLICY:
        return hui_policy(request, true);
    case HUI_ROOT_IOC_GRANT_SELF:
        return hui_grant(request);
    default:
        return -ENOTTY;
    }
}

#ifdef CONFIG_COMPAT
static long hui_root_compat_ioctl(struct file *file, unsigned int command, unsigned long arg)
{
    return hui_root_ioctl(file, command, (unsigned long)compat_ptr(arg));
}
#endif

static const struct file_operations hui_root_fops = {
    .owner = THIS_MODULE,
    .unlocked_ioctl = hui_root_ioctl,
#ifdef CONFIG_COMPAT
    .compat_ioctl = hui_root_compat_ioctl,
#endif
};

static struct miscdevice hui_root_device = {
    .minor = MISC_DYNAMIC_MINOR,
    .name = "hui_root",
    .fops = &hui_root_fops,
    /* Access to an fd is not authorization; every mutation checks live creds.
     * Android sepolicy and ueventd access rules remain an integration task.
     */
    .mode = 0666,
};

int hui_root_init(void)
{
    return misc_register(&hui_root_device);
}

void hui_root_exit(void)
{
    misc_deregister(&hui_root_device);
    memzero_explicit(hui_allowed, sizeof(hui_allowed));
    memzero_explicit(hui_signer, sizeof(hui_signer));
    hui_allowed_count = 0;
    hui_manager_uid = 0;
    hui_epoch = 0;
    hui_root_bound = false;
}
