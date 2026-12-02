#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>
#include <linux/cred.h>

// 我们需要在 Zygote fork 出新应用进程的那一刻，立刻给新进程打上标记，
// 这样后续的各个模块才知道“哦，这是个游戏进程，给他拉满性能”或者“这是反作弊，给他隔离”。
static struct kprobe kp_fork;

static int handler_pre_fork(struct kprobe *p, struct pt_regs *regs) {
    struct task_struct *parent = current;
    
    // 当 Zygote 要 fork 时
    if (strstr(parent->comm, "zygote")) {
        // 这里可以做前置标记，或者通过 tracepoint 挂载
        pr_debug("HUI Zygote: Fork detected from %s (PID: %d)\n", parent->comm, parent->pid);
    }
    return 0;
}

int __init huijui_zygote_init(void) {
    // 使用纯只读的 kprobe 监听 fork，安全合法，绝对不影响性能
    kp_fork.symbol_name = "kernel_clone"; // 5.10+ 内核
    kp_fork.pre_handler = handler_pre_fork;

    if (register_kprobe(&kp_fork) < 0) {
        kp_fork.symbol_name = "_do_fork"; // 兼容 5.10 以下
        if (register_kprobe(&kp_fork) < 0) {
            pr_err("HUI Zygote: Failed to register fork monitor\n");
            return -ENOENT;
        }
    }
    pr_info("HUI Zygote: Fork monitor initialized (Safe Read-Only)\n");
    return 0;
}

void __exit huijui_zygote_exit(void) {
    unregister_kprobe(&kp_fork);
}
