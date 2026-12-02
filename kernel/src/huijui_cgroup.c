#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/pid.h>
#include <linux/cpumask.h>
#include <linux/sched/task.h>

// 极致性能的关键：不要用内核去盲猜，直接把游戏进程绑定到 4-7 核心（假设是 8 核设备）
void hui_bind_to_prime_cores(pid_t pid, bool enable) {
    struct task_struct *task;
    cpumask_t mask;

    rcu_read_lock();
    task = pid_task(find_vpid(pid), PIDTYPE_PID);
    if (task) {
        get_task_struct(task);
        rcu_read_unlock();

        int nr_cpus = num_possible_cpus();
        if (enable && nr_cpus >= 8) {
            cpumask_clear(&mask);
            // 绑定到超大核 (4,5,6,7)
            cpumask_set_cpu(4, &mask);
            cpumask_set_cpu(5, &mask);
            cpumask_set_cpu(6, &mask);
            cpumask_set_cpu(7, &mask);
            set_cpus_allowed_ptr(task, &mask);
            pr_info("HUI Cgroup: Bound PID %d to Prime Cores\n", pid);
        } else {
            // 恢复全核调度
            cpumask_setall(&mask);
            set_cpus_allowed_ptr(task, &mask);
            pr_info("HUI Cgroup: Restored PID %d to all cores\n", pid);
        }
        put_task_struct(task);
    } else {
        rcu_read_unlock();
    }
}
EXPORT_SYMBOL_GPL(hui_bind_to_prime_cores);

int __init huijui_cgroup_init(void) {
    pr_info("HUI Cgroup: Core binding engine initialized\n");
    return 0;
}

void __exit huijui_cgroup_exit(void) {
}
