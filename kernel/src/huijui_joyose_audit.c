#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/workqueue.h>

// 这是一个纯审计模块，不干预任何行为。
// 它定期扫描系统进程，如果发现 Joyose 在异常状态（比如疯狂拉取云控），就记录日志。
static struct delayed_work hui_audit_work;

static void hui_joyose_audit_fn(struct work_struct *work) {
    struct task_struct *task;

    rcu_read_lock();
    for_each_process(task) {
        if (strstr(task->comm, "joyose")) {
            // 如果发现 Joyose 进程存在，且 CPU 占用异常，可以在这里发出警告
            // 比如：如果 task->se.sum_exec_runtime 在短时间内激增
            pr_info_ratelimited("HUI Audit: Joyose active (PID: %d)\n", task->pid);
        }
    }
    rcu_read_unlock();

    schedule_delayed_work(&hui_audit_work, msecs_to_jiffies(30000));
}

int __init huijui_joyose_audit_init(void) {
    INIT_DELAYED_WORK(&hui_audit_work, hui_joyose_audit_fn);
    schedule_delayed_work(&hui_audit_work, msecs_to_jiffies(10000));
    pr_info("HUI Audit: Joyose behavior monitor active\n");
    return 0;
}

void __exit huijui_joyose_audit_exit(void) {
    cancel_delayed_work_sync(&hui_audit_work);
}
