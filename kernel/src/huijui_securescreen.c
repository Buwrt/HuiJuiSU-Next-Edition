#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_securescreen_init(void) { pr_info("HUI: huijui_securescreen bypassed\n"); return 0; }
void __exit huijui_securescreen_exit(void) { }
