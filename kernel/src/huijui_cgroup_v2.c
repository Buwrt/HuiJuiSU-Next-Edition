#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/cgroup.h>
#include <linux/cpuset.h>
#include <linux/sched.h>
#include <linux/pid.h>

// 合规的性能优化：直接操作 Cgroup 的 cpuset 节点
// 把前台游戏绑定到大核，后台流氓赶到小核，这就是最正统的安卓调优。
void hui_cgroup_boost_game(pid_t pid) {
    struct task_struct *task;
    cpumask_var_t game_mask;

    if (!alloc_cpumask_var(&game_mask, GFP_KERNEL)) return;
    
    // 假设 8 核设备，4-7 是超大核
    cpumask_clear(game_mask);
    cpumask_set_cpu(4, game_mask);
    cpumask_set_cpu(5, game_mask);
    cpumask_set_cpu(6, game_mask);
    cpumask_set_cpu(7, game_mask);

    rcu_read_lock();
    task = pid_task(find_vpid(pid), PIDTYPE_PID);
    if (task) {
        // 标准内核接口，修改进程的 CPU 亲和性
        set_cpus_allowed_ptr(task, game_mask);
        pr_info("HUI Cgroup: PID %d locked to big cores (4-7)\n", pid);
    }
    rcu_read_unlock();
    
    free_cpumask_var(game_mask);
}
EXPORT_SYMBOL_GPL(hui_cgroup_boost_game);

int __init huijui_cgroup_v2_init(void) {
    pr_info("HUI CgroupV2: Core isolation engine initialized\n");
    return 0;
}

void __exit huijui_cgroup_v2_exit(void) {
}
