#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_joyose_guard_init(void) { pr_info("HUI: huijui_joyose_guard bypassed\n"); return 0; }
void __exit huijui_joyose_guard_exit(void) { }
