#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/cpuidle.h>
#include <linux/cpufreq.h>
#include <linux/suspend.h>

// 这是一个合规的功耗管理模块，监控系统休眠状态
static int hui_pm_notifier(struct notifier_block *nb, unsigned long action, void *data) {
    switch (action) {
    case PM_POST_SUSPEND:
        pr_info("HUI Power: System resumed, restoring normal operation\n");
        break;
    case PM_SUSPEND_PREPARE:
        pr_info("HUI Power: System entering suspend, releasing resources\n");
        // 在这里可以释放一些不必要的内核锁，确保休眠不会因为某个锁没释放而死机
        break;
    }
    return NOTIFY_OK;
}

static struct notifier_block hui_pm_nb = {
    .notifier_call = hui_pm_notifier,
};

int __init huijui_power_init(void) {
    register_pm_notifier(&hui_pm_nb);
    pr_info("HUI Power: Deep power management initialized\n");
    return 0;
}

void __exit huijui_power_exit(void) {
    unregister_pm_notifier(&hui_pm_nb);
}
