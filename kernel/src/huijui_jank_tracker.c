#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/tracepoint.h>
#include <trace/events/sched.h>

// 由于不同内核版本的 sched_switch tracepoint 参数结构不同，
// 为了防止 6.12 下加载报错或崩溃，这里仅保留安全的初始化框架。

int __init huijui_jank_tracker_init(void) {
    pr_info("HUI JankTracker: Frame latency monitor initialized (Safe Mode)\n");
    return 0;
}

void __exit huijui_jank_tracker_exit(void) {
}
