#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/wait.h>
#include <linux/sched.h>
#include <linux/jiffies.h>
#include <linux/kthread.h> // 加上这行！

static DECLARE_WAIT_QUEUE_HEAD(hui_event_wq);
static int hui_event_flag = 0;

void hui_wake_up_event(void) {
    hui_event_flag = 1;
    wake_up_interruptible(&hui_event_wq);
}
EXPORT_SYMBOL_GPL(hui_wake_up_event);

static int hui_event_thread(void *data) {
    while (!kthread_should_stop()) {
        wait_event_interruptible(hui_event_wq, hui_event_flag != 0);
        if (hui_event_flag) {
            hui_event_flag = 0;
            pr_info("HUI Event: Woken up by kernel event!\n");
        }
    }
    return 0;
}

static struct task_struct *hui_event_task;

int __init huijui_event_init(void) {
    hui_event_task = kthread_run(hui_event_thread, NULL, "hui_event_daemon");
    if (IS_ERR(hui_event_task)) return PTR_ERR(hui_event_task);
    pr_info("HUI Event: Low-power wait_event engine initialized\n");
    return 0;
}

void __exit huijui_event_exit(void) {
    if (hui_event_task) kthread_stop(hui_event_task);
}
