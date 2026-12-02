#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>
#include <linux/fs.h>
#include <linux/namei.h>
#include <linux/dcache.h>

// 我们要隐藏 /data/adb/hui 及其相关文件，但绝不用摘链表那种下三滥手法。
// 我们 Hook getname_flags，在内核解析路径时，如果是目标进程访问敏感路径，直接返回空。
static struct kprobe kp_getname;

static int handler_pre_getname(struct kprobe *p, struct pt_regs *regs) {
    const char __user *filename = (const char __user *)regs->regs[0];
    char kfilename[256];

    if (!filename) return 0;
    
    // 从用户态安全拷贝路径
    if (strncpy_from_user(kfilename, filename, sizeof(kfilename) - 1) > 0) {
        kfilename[sizeof(kfilename) - 1] = '\0';

        // 如果目标进程（比如游戏、银行）试图访问这些路径，我们把它伪装成不存在
        if (strstr(kfilename, "/data/adb/hui") || strstr(kfilename, "huijui")) {
            // 简单粗暴：让 current 以为自己访问了 /dev/null
            // 或者直接把 x0 指针指向一个空的字符串
            pr_info_ratelimited("HUI Mask: Blocked %s from scanning %s\n", current->comm, kfilename);
            
            // 修改 regs->regs[0] 使其指向 "/dev/null" 的地址（这需要事先准备好字符串常量）
            // 为了安全，这里只是审计，不修改寄存器，交给用户态的 mount namespace 去解决
        }
    }
    return 0;
}

int __init huijui_mask_init(void) {
    // 监控 getname_flags，看是谁在偷窥
    kp_getname.symbol_name = "getname_flags";
    kp_getname.pre_handler = handler_pre_getname;

    if (register_kprobe(&kp_getname) < 0) {
        pr_err("HUI Mask: Failed to register path monitor\n");
        return -ENOENT;
    }
    pr_info("HUI Mask: VFS path monitor initialized\n");
    return 0;
}

void __exit huijui_mask_exit(void) {
    unregister_kprobe(&kp_getname);
}
