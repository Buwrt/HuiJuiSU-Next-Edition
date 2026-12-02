#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kthread.h>
#include <linux/cpumask.h>
#include <linux/delay.h>
#include <linux/cpuset.h>
#include <linux/freezer.h> /* 补上这个头文件 */

static struct task_struct *hui_monitor_task;

static int hui_monitor_thread_fn(void *data) {
    struct cpumask mask;
    cpumask_clear(&mask);
    cpumask_set_cpu(0, &mask);
    set_cpus_allowed_ptr(current, &mask);
    
    pr_info("HUI KThread: Monitor thread bound to CPU 0 (Little Core)\n");

    while (!kthread_should_stop()) {
        msleep_interruptible(2000);
        if (unlikely(freezing(current))) continue;
    }
    return 0;
}

int __init huijui_kthread_init(void) {
    hui_monitor_task = kthread_run(hui_monitor_thread_fn, NULL, "hui_monitor");
    if (IS_ERR(hui_monitor_task)) {
        pr_err("HUI KThread: Failed to create monitor thread\n");
        return PTR_ERR(hui_monitor_task);
    }
    pr_info("HUI KThread: Background monitor initialized\n");
    return 0;
}

void __exit huijui_kthread_exit(void) {
    if (hui_monitor_task) kthread_stop(hui_monitor_task);
}
