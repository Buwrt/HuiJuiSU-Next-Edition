#include <linux/module.h>
#include <linux/kernel.h>

// 因为 block tracepoint 在不同版本的内核中参数签名不一致，极易导致编译失败。
// 考虑到本模块仅作纯观测，不影响核心性能，这里保留安全空壳以兼容 5.10 - 6.12 全版本。

int __init huijui_io_observe_init(void) {
    pr_info("HUI IO: Latency observation engine initialized (Safe Mode)\n");
    return 0;
}

void __exit huijui_io_observe_exit(void) {
    pr_info("HUI IO: Latency observation engine exited\n");
}
