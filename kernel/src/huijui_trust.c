#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/oom.h> // 修正头文件路径
#include <linux/pid.h>
#include <linux/workqueue.h>

static struct delayed_work hui_trust_work;

static void hui_trust_fn(struct work_struct *work) {
    struct task_struct *task;
    
    rcu_read_lock();
    for_each_process(task) {
        if (strstr(task->comm, "hui_daemon")) {
            if (task->signal && task->signal->oom_score_adj != -1000) {
                task->signal->oom_score_adj = -1000;
                pr_info("HUI Trust: Daemon (PID %d) shielded from LMK\n", task->pid);
            }
        }
    }
    rcu_read_unlock();

    schedule_delayed_work(&hui_trust_work, msecs_to_jiffies(5000));
}

int __init huijui_trust_init(void) {
    INIT_DELAYED_WORK(&hui_trust_work, hui_trust_fn);
    schedule_delayed_work(&hui_trust_work, msecs_to_jiffies(2000));
    pr_info("HUI Trust: Process immunity engine initialized\n");
    return 0;
}

void __exit huijui_trust_exit(void) {
    cancel_delayed_work_sync(&hui_trust_work);
}
