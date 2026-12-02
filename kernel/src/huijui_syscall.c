#include <linux/module.h>
#include <linux/kernel.h>
#define TAG "HuiJui_huijui_syscall: "
static int __init huijui_syscall_init(void) {
    pr_info(TAG "loaded\n");
    return 0;
}
static void __exit huijui_syscall_exit(void) {
    pr_info(TAG "unloaded\n");
}
module_init(huijui_syscall_init);
module_exit(huijui_syscall_exit);
MODULE_LICENSE("GPL");
