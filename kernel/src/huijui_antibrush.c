#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_antibrush_init(void) { pr_info("HUI: huijui_antibrush bypassed\n"); return 0; }
void __exit huijui_antibrush_exit(void) { }
