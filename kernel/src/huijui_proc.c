#include <linux/module.h>
#include <linux/kernel.h>
#define TAG "HuiJui_huijui_proc: "
static int __init huijui_proc_init(void) {
    pr_info(TAG "loaded\n");
    return 0;
}
static void __exit huijui_proc_exit(void) {
    pr_info(TAG "unloaded\n");
}
module_init(huijui_proc_init);
module_exit(huijui_proc_exit);
MODULE_LICENSE("GPL");
