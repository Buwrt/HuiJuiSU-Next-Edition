#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/miscdevice.h>
#include <linux/fs.h>
#include <linux/uaccess.h>
#include <linux/cred.h>
#include <linux/sched.h>
#include <linux/kallsyms.h>
#include <linux/version.h>
#include <linux/stackprotector.h>
#include <linux/random.h>

#define TAG "HuiJuiCore: "
#define DEV_NAME "huijui"

// 移植 SukiSU 的栈保护逻辑（防跨版本崩溃）
#if defined(CONFIG_STACKPROTECTOR) && defined(CONFIG_ARM64) && defined(MODULE) && !defined(CONFIG_STACKPROTECTOR_PER_TASK)
unsigned long __stack_chk_guard __ro_after_init __attribute__((visibility("hidden")));
__attribute__((no_stack_protector)) void __init hj_setup_stack_chk_guard(void) {
    unsigned long canary;
    get_random_bytes(&canary, sizeof(canary));
    canary ^= LINUX_VERSION_CODE;
    canary &= CANARY_MASK;
    __stack_chk_guard = canary;
}
#endif

static int (*commit_creds_fn)(struct cred *new);

static int find_commit_creds_cb(void *data, unsigned long addr) {
    *(unsigned long *)data = addr;
    return 0;
}

static void resolve_symbols(void) {
    unsigned long addr = 0;
#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 1, 0)
    extern int kallsyms_on_each_match_symbol(int (*fn)(void *, unsigned long), const char *name, void *data);
    if (kallsyms_on_each_match_symbol(find_commit_creds_cb, "commit_creds", &addr) != 0) {
        pr_err(TAG "Cannot find commit_creds\n");
    }
#else
    addr = kallsyms_lookup_name("commit_creds");
#endif
    if (addr) commit_creds_fn = (void *)addr;
}

static void hj_escalate_root(void) {
    struct cred *new;
    if (!commit_creds_fn) return;
    new = prepare_creds();
    if (!new) return;
    new->uid.val = 0; new->gid.val = 0;
    new->euid.val = 0; new->egid.val = 0;
    new->fsuid.val = 0; new->fsgid.val = 0;
    new->cap_effective = CAP_FULL_SET;
    new->cap_permitted = CAP_FULL_SET;
    commit_creds_fn(new);
    pr_info(TAG "App escalated to root!\n");
}

static long huijui_ioctl(struct file *filp, unsigned int cmd, unsigned long arg) {
    switch (cmd) {
        case 0x4801: return 0;
        case 0x4802: hj_escalate_root(); return 0;
        default: return -EINVAL;
    }
}

static const struct file_operations huijui_fops = {
    .owner = THIS_MODULE,
    .unlocked_ioctl = huijui_ioctl,
};

static struct miscdevice huijui_dev = {
    .minor = MISC_DYNAMIC_MINOR,
    .name = DEV_NAME,
    .fops = &huijui_fops,
    .mode = 0666,
};

static int __init hj_init(void) {
    resolve_symbols();
    int ret = misc_register(&huijui_dev);
    if (ret) return ret;
    pr_info(TAG "Core ready\n");
    return 0;
}

static void __exit hj_exit(void) {
    misc_deregister(&huijui_dev);
}

module_init(hj_init);
module_exit(hj_exit);
MODULE_LICENSE("GPL");
