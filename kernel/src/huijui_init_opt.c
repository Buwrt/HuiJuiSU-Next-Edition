#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/async.h>

// 原先的模块初始化（如注册一堆kprobe）非常耗时，会导致开机卡Logo。
// 我们用异步机制把它踢到后台，让系统UI先起来。
static void __init hui_async_init(void *data, async_cookie_t cookie) {
    extern int huijui_sched_init(void);
    extern int huijui_vmscan_init(void);
    extern int huijui_guard_init(void);
    extern int huijui_hook_init(void);
    
    pr_info("HUI Init: Starting async subsystem loading...\n");
    
    // 这些挂载操作放在异步里，不阻塞开机
    huijui_hook_init();
    huijui_guard_init();
    huijui_sched_init();
    huijui_vmscan_init();
    
    pr_info("HUI Init: All async subsystems loaded.\n");
}

int __init huijui_async_init_entry(void) {
    // 将最耗时的 kprobe 注册丢进异步队列
    async_schedule(hui_async_init, NULL);
    return 0;
}
