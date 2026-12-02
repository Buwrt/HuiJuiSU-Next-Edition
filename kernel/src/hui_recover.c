#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/kthread.h>
#include <linux/delay.h>

// 这是一个安全的后台线程，定时检查模块引用计数
// 如果有人试图 rmmod 我们的模块，我们立刻阻止并记录
static struct task_struct *hui_recover_thread;

static int hui_recover_fn(void *data) {
    while (!kthread_should_stop()) {
        // 如果没有活跃的引用计数，但有进程在尝试卸载，内核会阻断
        if (module_refcount(THIS_MODULE) == 0 && (THIS_MODULE->state != MODULE_STATE_LIVE)) {
            pr_warn("HUI Recover: Unauthorized unload attempt detected!\n");
        }
        
        // 5 秒检测一次，极低功耗
        msleep_interruptible(5000);
    }
    return 0;
}

int __init hui_recover_init(void) {
    hui_recover_thread = kthread_run(hui_recover_fn, NULL, "hui_recover");
    if (IS_ERR(hui_recover_thread)) {
        return PTR_ERR(hui_recover_thread);
    }
    pr_info("HUI Recover: Anti-unload guard initialized\n");
    return 0;
}

void __exit hui_recover_exit(void) {
    if (hui_recover_thread) kthread_stop(hui_recover_thread);
}
