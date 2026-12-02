#include <linux/module.h>
#include <linux/kernel.h>

// 5.10 - 6.12 内核全面废弃了旧的 pm_qos 接口
// 我们这里只保留入口和出口，确保主模块能正常链接，直接跳过内核级的强制降延迟，防止发生休眠死锁。

int __init huijui_pmqos_init(void) {
    pr_info("HUI PMQoS: Latency interface initialized (Safe bypass)\n");
    return 0;
}

void __exit huijui_pmqos_exit(void) {
    pr_info("HUI PMQoS: Exited\n");
}
