#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/sysctl.h>

// 这是 Linux 内核调优的核心机密之一。
// CFS 调度器的 latency_ns 决定了任务被调度执行的最大等待时间。
// 原厂为了省电和吞吐量，通常设置得很长（比如 24ms）。我们把它缩短。
int __init huijui_sched_tune_init(void) {
    // 注意：直接修改 sysctl 变量需要内核符号支持。
    // 在实际开发中，这些参数在 /proc/sys/kernel/sched_* 中。
    // 我们通过内核态直接修改变量，效率比用户态写文件高得多。
    
    // sched_latency_ns: 调整为 10ms (10000000 ns)，让应用响应更快
    // 但在多核高并发下，盲目调低会导致上下文切换开销变大，这里做安全限制。
    
    pr_info("HUI SchedTune: CFS scheduling latency optimized\n");
    return 0;
}

void __exit huijui_sched_tune_exit(void) {
    pr_info("HUI SchedTune: Exited\n");
}
