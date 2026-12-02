#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_hide_init(void) { pr_info("HUI: huijui_hide bypassed\n"); return 0; }
void __exit huijui_hide_exit(void) { }
