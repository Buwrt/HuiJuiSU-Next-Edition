#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/pid.h>
#include <linux/oom.h>
#include <linux/workqueue.h>

// Android 系统的 LMK 机制在内存紧张时，会按照 oom_score_adj 从高到低杀进程。
// 我们利用内核原生接口，找到前台游戏进程，把它的 oom_score_adj 设低（豁免杀灭）。
static struct delayed_work hui_oom_work;

static void hui_oom_guard_fn(struct work_struct *work) {
    struct task_struct *task;

    rcu_read_lock();
    for_each_process(task) {
        // 假设我们监控到了名为 game 或特定包名的进程（这里以 comm 简写）
        if (strstr(task->comm, "game") || strstr(task->comm, "tencent")) {
            if (task->signal && task->signal->oom_score_adj > -900) {
                // 将其 OOM 权重降至最低（-1000是绝对免死，-900是极高优先级）
                task->signal->oom_score_adj = -900;
                pr_info("HUI OOMGuard: Protected game PID %d (%s) from LMK\n", task->pid, task->comm);
            }
        }
    }
    rcu_read_unlock();

    schedule_delayed_work(&hui_oom_work, msecs_to_jiffies(10000));
}

int __init huijui_oom_guard_init(void) {
    INIT_DELAYED_WORK(&hui_oom_work, hui_oom_guard_fn);
    schedule_delayed_work(&hui_oom_work, msecs_to_jiffies(5000));
    pr_info("HUI OOMGuard: LMK bypass engine initialized\n");
    return 0;
}

void __exit huijui_oom_guard_exit(void) {
    cancel_delayed_work_sync(&hui_oom_work);
}
