#include <linux/module.h>
#include <linux/kernel.h>

// eBPF 接口在低版本 GKI 中受限，这里提供一个安全的空实现。
// 保证模块主入口链接成功，同时不影响系统稳定性。

int __init huijui_ebpf_init(void) {
    pr_info("HUI eBPF: Safe performance auditing framework initialized (Skeleton)\n");
    return 0;
}

void __exit huijui_ebpf_exit(void) {
    pr_info("HUI eBPF: Framework exited\n");
}
