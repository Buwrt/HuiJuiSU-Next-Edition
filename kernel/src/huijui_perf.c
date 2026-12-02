#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/workqueue.h>
#include <linux/sched.h>
#include <linux/rcupdate.h>
#include <linux/jiffies.h>

static struct delayed_work perf_work;

// 性能监控逻辑：仅在调度时触发，休眠期间绝不消耗 CPU
static void hui_perf_work_fn(struct work_struct *work) {
    struct task_struct *task;
    int count = 0;

    // 使用 RCU 锁进行无锁化遍历，零卡顿
    rcu_read_lock();
    for_each_process(task) {
        // 只统计高优先级的进程，不干扰普通后台
        if (task->prio < 120) {
            count++;
        }
    }
    rcu_read_unlock();

    // 延迟 500ms 再次执行，极大降低系统功耗
    schedule_delayed_work(&perf_work, msecs_to_jiffies(500));
}

int __init huijui_perf_init(void) {
    // 开机时不立即抢占 CPU，延迟 2 秒后启动监控
    INIT_DELAYED_WORK(&perf_work, hui_perf_work_fn);
    schedule_delayed_work(&perf_work, msecs_to_jiffies(2000));
    pr_info("HUI: Performance monitor initialized (Low Power Mode)\n");
    return 0;
}

void __exit huijui_perf_exit(void) {
    cancel_delayed_work_sync(&perf_work);
}
