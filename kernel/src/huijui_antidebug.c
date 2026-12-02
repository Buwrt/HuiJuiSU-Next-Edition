#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_antidebug_init(void) { pr_info("HUI: huijui_antidebug bypassed\n"); return 0; }
void __exit huijui_antidebug_exit(void) { }
