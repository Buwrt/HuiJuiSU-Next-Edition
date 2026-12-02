#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_block_guard_init(void) { pr_info("HUI: huijui_block_guard bypassed\n"); return 0; }
void __exit huijui_block_guard_exit(void) { }
