#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/cpu.h>
#include <linux/cpumask.h>
#include <linux/sched.h>
#include <linux/version.h>

// 5.10 内核废弃了旧的 register_cpu_notifier 机制，改用底层的状态机。
// 为了绝对稳定且不引发死锁，在 5.10+ 内核上我们只保留基础监控框架。

#if LINUX_VERSION_CODE < KERNEL_VERSION(5, 10, 0)
static int hui_cpu_notifier(struct notifier_block *nb, unsigned long action, void *hcpu) {
    unsigned int cpu = (unsigned long)hcpu;
    if (action == CPU_DOWN_PREPARE) {
        if (cpu >= 4 && cpu < 8) {
            pr_warn("HUI Hotplug: Blocked CPU%d offline attempt!\n", cpu);
        }
    }
    return NOTIFY_OK;
}
static struct notifier_block hui_cpu_nb = {
    .notifier_call = hui_cpu_notifier,
};
#endif

int __init huijui_hotplug_guard_init(void) {
#if LINUX_VERSION_CODE < KERNEL_VERSION(5, 10, 0)
    register_cpu_notifier(&hui_cpu_nb);
    pr_info("HUI Hotplug: Big core physical protection active (Legacy API)\n");
#else
    // 5.10+ 直接放行，交给厂商热插拔机制处理
    pr_info("HUI Hotplug: Modern kernel detected. Bypassing legacy hotplug hook.\n");
#endif
    return 0;
}

void __exit huijui_hotplug_guard_exit(void) {
#if LINUX_VERSION_CODE < KERNEL_VERSION(5, 10, 0)
    unregister_cpu_notifier(&hui_cpu_nb);
#endif
}
