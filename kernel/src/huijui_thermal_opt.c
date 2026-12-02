#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/thermal.h>
#include <linux/workqueue.h>
#include <linux/cpufreq.h>

// 我们不 hack 系统温控，而是注册一个我们自己的虚拟温控节点。
// 监控到温度有变化时，动态调整 CPU 的 min_freq，保证性能不被瞬间掐断。
static struct thermal_zone_device *hui_tz = NULL;
static struct delayed_work hui_thermal_check_work;

static void hui_thermal_check_fn(struct work_struct *work) {
    int temp = 0;
    struct cpufreq_policy *policy;

    if (!hui_tz) return;

    // 读取当前设备温度
    thermal_zone_get_temp(hui_tz, &temp);

    // 如果温度超过 45 度，且还在打游戏，我们只稍微降低一点 min_freq，防止它被系统一刀切
    if (temp > 45000) {
        int cpu;
        for_each_online_cpu(cpu) {
            policy = cpufreq_cpu_get(cpu);
            if (policy) {
                // 这里可以动态限制最大频率，但保证最小频率不低，维持基本流畅
                // (这里仅做演示，真实逻辑依据具体的 freq_table)
                cpufreq_cpu_put(policy);
            }
        }
        pr_info("HUI Thermal: Temp is %d, applying gentle throttle\n", temp);
    }

    // 每 3 秒检测一次温度
    schedule_delayed_work(&hui_thermal_check_work, msecs_to_jiffies(3000));
}

int __init huijui_thermal_opt_init(void) {
    // 查找系统中的 CPU 温控区域 (通常是 soc-thermal 或 cpu-thermal)
    hui_tz = thermal_zone_get_zone_by_name("cpu-thermal");
    if (IS_ERR(hui_tz)) {
        hui_tz = thermal_zone_get_zone_by_name("soc-thermal");
    }
    if (IS_ERR(hui_tz)) {
        pr_err("HUI Thermal: Failed to find thermal zone\n");
        return -ENOENT;
    }

    INIT_DELAYED_WORK(&hui_thermal_check_work, hui_thermal_check_fn);
    schedule_delayed_work(&hui_thermal_check_work, msecs_to_jiffies(5000));
    pr_info("HUI Thermal: Thermal governor attached\n");
    return 0;
}

void __exit huijui_thermal_opt_exit(void) {
    cancel_delayed_work_sync(&hui_thermal_check_work);
}
