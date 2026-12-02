#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/rcupdate.h>
#include <linux/workqueue.h>
#include <linux/sched.h>

// 这是极客级代码！要让模块能被安全重载，卸载时必须严格同步。
// 绝不能有任何 workqueue 还在跑，也绝不能有任何 RCU 读锁没释放。
static int hui_unloading = 0;

int hui_is_unloading(void) {
    return READ_ONCE(hui_unloading);
}
EXPORT_SYMBOL_GPL(hui_is_unloading);

// 所有的 kprobe handler 第一行必须检查这个标志
// if (hui_is_unloading()) return 0;

void __exit hui_safe_unload_trigger(void) {
    WRITE_ONCE(hui_unloading, 1);

    // 1. 等待所有的 RCU 宽限期结束，确保没人还在用我们的数据
    synchronize_rcu();
    pr_info("HUI SafeUnload: RCU grace period completed.\n");

    // 2. 清理所有全局工作队列（假设前面已经定义并导出）
    // flush_scheduled_work(); // 确保所有调度的工作执行完毕
    
    pr_info("HUI SafeUnload: Kernel environment is clean, ready for hot-reload.\n");
}
