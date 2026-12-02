#include <linux/module.h>
#include <linux/kernel.h>
int __init huijui_kernel_mount_init(void) { pr_info("HUI: huijui_kernel_mount bypassed\n"); return 0; }
void __exit huijui_kernel_mount_exit(void) { }
