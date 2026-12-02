#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/pid.h>
#include <uapi/linux/sched/types.h>

// UCLAMP 是 ARM 架构 EAS (Energy Aware Scheduling) 的核心。
// 我们把游戏的 util_min 设成最大值，调度器就会强制把大核频率拉满。
void hui_uclamp_boost_game(pid_t pid, bool enable) {
    struct task_struct *task;
    struct sched_attr attr = {0};

    rcu_read_lock();
    task = pid_task(find_vpid(pid), PIDTYPE_PID);
    if (task) {
        get_task_struct(task);
        rcu_read_unlock();

        // 不改变调度策略，只修改 UCLAMP 的上下限
        attr.sched_flags = SCHED_FLAG_UTIL_CLAMP_MIN | SCHED_FLAG_UTIL_CLAMP_MAX;
        
        // SCHED_CAPACITY_SCALE 是内核定义的满算力(1024)
        if (enable) {
            attr.sched_util_min = SCHED_CAPACITY_SCALE; // 强制大核满频率
            attr.sched_util_max = SCHED_CAPACITY_SCALE; 
            pr_info("HUI UCLAMP: Boosted game PID %d to MAX performance\n", pid);
        } else {
            attr.sched_util_min = 0; // 恢复默认
            attr.sched_util_max = SCHED_CAPACITY_SCALE;
            pr_info("HUI UCLAMP: Restored game PID %d to default\n", pid);
        }
        
        // 使用标准的 sched_setattr 接口（需确保内核 CONFIG_UCLAMP_TASK 开启）
        sched_setattr(task, &attr);
        put_task_struct(task);
    } else {
        rcu_read_unlock();
    }
}
EXPORT_SYMBOL_GPL(hui_uclamp_boost_game);

int __init huijui_uclamp_init(void) {
    pr_info("HUI UCLAMP: EAS Scheduler booster initialized\n");
    return 0;
}

void __exit huijui_uclamp_exit(void) {
}
