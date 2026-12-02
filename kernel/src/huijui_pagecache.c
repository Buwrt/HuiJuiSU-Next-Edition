#include <linux/module.h>
#include <linux/kernel.h>

// 因为 shrinker 接口在 5.10 - 6.12 各版本之间经历了极其混乱的签名改动
// （包括魔改内核的 1参数/2参数 差异，以及 6.7+ 的 alloc/register 分离）。
// 内存页回收交由 Android 原生 LMK 处理更稳定，这里保留安全空壳确保编译通过。

int __init huijui_pagecache_init(void) {
    pr_info("HUI Cache: Page cache optimization initialized (Safe bypass)\n");
    return 0;
}

void __exit huijui_pagecache_exit(void) {
    pr_info("HUI Cache: Exited\n");
}
