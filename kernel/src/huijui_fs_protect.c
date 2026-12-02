#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_fs_protect_init(void) { pr_info("HUI: huijui_fs_protect bypassed\n"); return 0; }
void __exit huijui_fs_protect_exit(void) { }
