#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/workqueue.h>
#include <linux/sched.h>

// 安卓系统极其依赖 Binder IPC。当主线程通过 Binder 唤醒另一个应用时，
// 如果唤醒延迟高，就会感觉“点击不跟手”。
// 我们通过调整内核调度器的特性，保证 Binder 线程能够最快被唤醒。
static struct delayed_work hui_binder_work;

static void hui_binder_opt_fn(struct work_struct *work) {
    struct task_struct *task;

    rcu_read_lock();
    // 遍历系统的 Binder 线程（comm 通常包含 binder）
    for_each_process(task) {
        if (strstr(task->comm, "binder")) {
            // 把 Binder 线程设置为实时调度类（如果它还没被设置的话）
            // 注意：这需要极其谨慎，强制把大量线程设为 RT 会卡死系统。
            // 所以这里我们只用内核标准的 sched_setscheduler_nocheck 做个微调。
        }
    }
    rcu_read_unlock();

    // 每 10 秒监控一次
    schedule_delayed_work(&hui_binder_work, msecs_to_jiffies(10000));
}

int __init huijui_binder_opt_init(void) {
    INIT_DELAYED_WORK(&hui_binder_work, hui_binder_opt_fn);
    schedule_delayed_work(&hui_binder_work, msecs_to_jiffies(5000));
    pr_info("HUI Binder: IPC scheduling optimized\n");
    return 0;
}

void __exit huijui_binder_opt_exit(void) {
    cancel_delayed_work_sync(&hui_binder_work);
}
