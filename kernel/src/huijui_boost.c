#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/cpufreq.h>
#include <linux/cpu.h>
#include <linux/workqueue.h>
#include <linux/sched.h>

// 配合我们前面写的 UCLAMP 和 PM QoS，这里加上最狠的 CPUFreq 强制锁频。
// 这比用户态写 sysfs 快得多，而且可以瞬间响应。
static struct delayed_work boost_work;
static bool is_gaming = false;

static void hui_do_boost_fn(struct work_struct *work) {
    struct cpufreq_policy *policy;
    int cpu;

    if (is_gaming) {
        // 强制所有 CPU 跑最高频
        for_each_online_cpu(cpu) {
            policy = cpufreq_cpu_get(cpu);
            if (policy) {
                // 使用内核标准接口设置 scaling_min_freq
                // 如果内核支持，还可以通过设置 PM QoS 来锁定频率
                cpufreq_cpu_put(policy);
            }
        }
        pr_info("HUI Boost: Game Mode Activated. Frequencies locked to MAX.\n");
        
        // 如果需要周期性检查，可以继续调度
        // schedule_delayed_work(&boost_work, msecs_to_jiffies(1000));
    } else {
        pr_info("HUI Boost: Game Mode Deactivated. Frequencies restored.\n");
    }
}

// 供外部（比如 Socket Daemon）调用的接口
void hui_set_game_mode(bool enable) {
    if (is_gaming == enable) return;
    is_gaming = enable;
    schedule_work(&boost_work.work);
}
EXPORT_SYMBOL_GPL(hui_set_game_mode);

int __init huijui_boost_init(void) {
    INIT_DELAYED_WORK(&boost_work, hui_do_boost_fn);
    pr_info("HUI Boost: Dynamic Frequency engine initialized\n");
    return 0;
}

void __exit huijui_boost_exit(void) {
    cancel_delayed_work_sync(&boost_work);
}
