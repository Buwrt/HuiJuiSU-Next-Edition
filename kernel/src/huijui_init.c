#include <linux/module.h>
#include <linux/kernel.h>
#define TAG "HuiJui_huijui_init: "
static int __init huijui_init_init(void) {
    pr_info(TAG "loaded\n");
    return 0;
}
static void __exit huijui_init_exit(void) {
    pr_info(TAG "unloaded\n");
}
module_init(huijui_init_init);
module_exit(huijui_init_exit);
MODULE_LICENSE("GPL");
