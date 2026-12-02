#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>
#include <linux/uaccess.h>

// 系统进程或者恶意脚本有时会执行 rmmod 干掉我们的模块。
// 我们监控底层的 delete_module 调用，谁动我们的模块，直接拒绝！
static struct kprobe kp_del_mod;

static int handler_pre_del_mod(struct kprobe *p, struct pt_regs *regs) {
    const char __user *name_user = (const char __user *)regs->regs[0];
    char kname[128];

    if (!name_user) return 0;
    if (strncpy_from_user(kname, name_user, sizeof(kname) - 1) <= 0) return 0;
    kname[sizeof(kname) - 1] = '\0';

    // 拦截针对我们模块的卸载
    if (strstr(kname, "hui_all") || strstr(kname, "hui")) {
        pr_warn("HUI Armor: BLOCKED rmmod attempt from %s for module %s\n", current->comm, kname);
        
        // 篡改返回值，直接返回 -EPERM (Operation not permitted)
        regs->regs[0] = -EPERM;
        instruction_pointer_set(regs, (unsigned long)p->addr + 4);
    }
    return 0;
}

int __init hui_armor_init(void) {
    kp_del_mod.symbol_name = "delete_module"; // 或者 __arm64_sys_delete_module
    kp_del_mod.pre_handler = handler_pre_del_mod;
    
    if (register_kprobe(&kp_del_mod) < 0) {
        pr_err("HUI Armor: Failed to register delete_module hook\n");
        return -ENOENT;
    }
    pr_info("HUI Armor: Anti-rmmod armor fully activated\n");
    return 0;
}

void __exit hui_armor_exit(void) {
    unregister_kprobe(&kp_del_mod);
}
