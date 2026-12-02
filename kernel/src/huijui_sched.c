#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/cpufreq.h>
#include <linux/cpumask.h>
#include <linux/kprobes.h>

// 目标：当高优先级游戏进程被唤醒时，直接踢到大核，避免小核排队导致的卡顿
static struct kprobe kp_wakeup;

static int handler_pre_wakeup(struct kprobe *p, struct pt_regs *regs) {
    // ARM64 标准传参，x0 是 task_struct 指针
    struct task_struct *task = (struct task_struct *)regs->regs[0];
    
    if (!task) return 0;

    // 假设我们要给前台的高优先级游戏加速 (Prio < 120 通常包含交互进程)
    if (task->prio < 120) {
        // 动态调整 CPU 亲和性（限制到 4-7 大核，假设是 8 核手机）
        // 注意：如果设备不是 8 核，这里要做判断。为了不崩溃，使用动态获取的 cpu 数量
        int nr_cpus = num_possible_cpus();
        if (nr_cpus >= 8) {
            cpumask_t mask;
            cpumask_clear(&mask);
            cpumask_set_cpu(4, &mask);
            cpumask_set_cpu(5, &mask);
            cpumask_set_cpu(6, &mask);
            cpumask_set_cpu(7, &mask);
            
            // 强制绑核（如果在临界区，需要小心。但在唤醒前操作相对安全）
            set_cpus_allowed_ptr(task, &mask);
        }
    }
    return 0;
}

int __init huijui_sched_init(void) {
    kp_wakeup.symbol_name = "try_to_wake_up";
    kp_wakeup.pre_handler = handler_pre_wakeup;
    
    if (register_kprobe(&kp_wakeup) < 0) {
        pr_err("HUI Sched: Failed to hook try_to_wake_up\n");
        return -ENOENT;
    }
    pr_info("HUI Sched: High-speed wakeup routing initialized\n");
    return 0;
}

void __exit huijui_sched_exit(void) {
    unregister_kprobe(&kp_wakeup);
}
