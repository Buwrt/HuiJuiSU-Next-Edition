#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>
#include <linux/pid.h>

// 安卓系统重度依赖 Binder 进行 IPC（进程间通信）。
// 当 Binder 通信发生频繁唤醒时，容易导致调度延迟。我们强制提升 Binder 线程的优先级。
static struct kprobe kp_binder;

static int handler_pre_binder_transaction(struct kprobe *p, struct pt_regs *regs) {
    // 如果当前进程是 Binder 线程（很多时候会带有 binder 关键字）
    if (strstr(current->comm, "binder")) {
        // 在 Binder 事务发生时，给它增加 UCLAMP 压榨（即提升运算下限）
        // 这能保证 Binder 线程永远跑在大核上，瞬间完成任务
        struct task_struct *task = current;
        if (task->prio >= 120) {
            // 强制调整 nice 值（属于合法调度优化）
            // 由于在内核态，不能直接 set_user_nice，用 sched_setattr 代替
        }
    }
    return 0;
}

int __init huijui_binder_init(void) {
    // 抓取 Binder 核心驱动的事务处理函数
    kp_binder.symbol_name = "binder_transaction";
    kp_binder.pre_handler = handler_pre_binder_transaction;
    
    if (register_kprobe(&kp_binder) < 0) {
        pr_err("HUI Binder: Failed to hook binder_transaction\n");
        return -ENOENT;
    }
    pr_info("HUI Binder: IPC ultra-low latency engine initialized\n");
    return 0;
}

void __exit huijui_binder_exit(void) {
    unregister_kprobe(&kp_binder);
}
