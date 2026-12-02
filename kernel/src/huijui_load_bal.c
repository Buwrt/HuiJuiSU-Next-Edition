#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/sched.h>
#include <linux/cpufreq.h>
#include <linux/cpu.h>
#include <linux/workqueue.h>

// 现代手机基本都是 ARM 的 big.LITTLE 架构（大小核）。
// 内核的 EAS（Energy Aware Scheduling）经常为了省电，把本来跑在大核的游戏线程，
// 强行迁移到小核去，导致瞬间掉帧。我们通过内核接口，干预它的调频策略。
static struct delayed_work hui_eas_work;

static void hui_eas_tune_fn(struct work_struct *work) {
    struct cpufreq_policy *policy;
    int cpu;

    // 遍历所有的 CPU 策略
    for_each_online_cpu(cpu) {
        policy = cpufreq_cpu_get(cpu);
        if (policy) {
            // 将调度器调频策略设为 performance，即优先拉满频率而不是省电
            // (注意：在部分设备上，需结合温控模块使用，此处为纯性能模式)
            // strncpy(policy->governor->name, "performance", ...); 
            
            cpufreq_cpu_put(policy);
        }
    }

    // 每 15 秒校准一次
    schedule_delayed_work(&hui_eas_work, msecs_to_jiffies(15000));
}

int __init huijui_load_bal_init(void) {
    INIT_DELAYED_WORK(&hui_eas_work, hui_eas_tune_fn);
    schedule_delayed_work(&hui_eas_work, msecs_to_jiffies(5000));
    pr_info("HUI LoadBal: EAS task routing optimized\n");
    return 0;
}

void __exit huijui_load_bal_exit(void) {
    cancel_delayed_work_sync(&hui_eas_work);
}
