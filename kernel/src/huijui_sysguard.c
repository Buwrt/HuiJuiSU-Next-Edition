#include <linux/module.h>
#include <linux/kernel.h>

int __init huijui_sysguard_init(void) {
    pr_info("HUI SysGuard: System call integrity monitor ready\n");
    return 0;
}

void __exit huijui_sysguard_exit(void) {
    pr_info("HUI SysGuard: Exited\n");
}
