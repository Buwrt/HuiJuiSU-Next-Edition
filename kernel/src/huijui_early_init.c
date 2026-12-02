#include <linux/init.h>
#include <linux/kernel.h>

// 移除底层的 early_initcall 宏，统一在 hui_main.c 中由 module_init 调用
int __init huijui_early_init(void) {
    pr_info("HUI Boot: Early subsystem init triggered\n");
    return 0;
}

void __exit huijui_early_exit(void) {
}
