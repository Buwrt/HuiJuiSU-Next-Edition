#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/rcupdate.h>
#include <linux/workqueue.h>

// 很多开发者写 LKM 只管加载不管卸载，最后导致 rmmod 的时候内核 Panic。
// 我们提供一个统一的安全退出接口，确保所有的异步任务、RCU 资源全部安全回收。
extern void __exit hui_core_exit(void);
extern void __exit huijui_perf_exit(void);
extern void __exit huijui_wq_exit(void);

void __exit hui_all_safe_exit(void) {
    pr_info("HUI Exit: Starting safe shutdown sequence...\n");

    // 1. 先停掉所有产生异步任务的模块（Workqueue, Kthread）
    huijui_wq_exit();
    huijui_perf_exit();

    // 2. 等待一个完整的 RCU 宽限期，确保所有正在执行的读锁全部释放
    // 这一步极其关键，是防止 use-after-free 的终极武器
    synchronize_rcu();
    pr_info("HUI Exit: RCU grace period completed.\n");

    // 3. 最后卸载核心通信和内存模块
    hui_core_exit();

    pr_info("HUI Exit: All modules safely unloaded.\n");
}
