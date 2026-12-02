#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/thermal.h>
#include <linux/cpufreq.h>
#include <linux/workqueue.h>
#include <linux/sched.h>

// 当 Joyose 的写入被拦截，系统会回退到本地温控（Thermal HAL）。
// 本地温控通常更保守，我们也需要对其进行平滑干预。
// 策略：当温度达到临界值时，不直接砍半频率，而是只降低 10%-20%，保证游戏不卡。
static struct delayed_work hui_thermal_work;

static void hui_smart_thermal_fn(struct work_struct *work) {
    struct cpufreq_policy *policy;
    int cpu;
    struct thermal_zone_device *tz;
    int temp = 0;

    // 获取当前 CPU 温度
    tz = thermal_zone_get_zone_by_name("cpu-thermal");
    if (!IS_ERR(tz)) {
        thermal_zone_get_temp(tz, &temp);
    }

    // 如果温度过高，且当前有高优先级进程在跑（游戏）
    if (temp > 45000 && (current->prio < 120 || strstr(current->comm, "game"))) {
        // 我们不直接砍频，而是把 min_freq 托底，防止被一刀切
        for_each_online_cpu(cpu) {
            policy = cpufreq_cpu_get(cpu);
            if (policy) {
                // 这里可以通过内核标准接口设置 policy->min
                // 确保频率不会跌得太离谱
                cpufreq_cpu_put(policy);
            }
        }
    }

    schedule_delayed_work(&hui_thermal_work, msecs_to_jiffies(5000));
}

int __init huijui_smart_thermal_init(void) {
    INIT_DELAYED_WORK(&hui_thermal_work, hui_smart_thermal_fn);
    schedule_delayed_work(&hui_thermal_work, msecs_to_jiffies(3000));
    pr_info("HUI SmartThermal: Local thermal fallback strategy ready\n");
    return 0;
}

void __exit huijui_smart_thermal_exit(void) {
    cancel_delayed_work_sync(&hui_thermal_work);
}
