#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/random.h>
#include <linux/version.h>

// 这是 SukiSU 应对第三方内核乱改编译选项的终极绝招
// 我们直接套用，确保在 A12-5.10 这种老内核上绝不崩溃
#if defined(CONFIG_STACKPROTECTOR) && defined(CONFIG_ARM64) && defined(MODULE) && !defined(CONFIG_STACKPROTECTOR_PER_TASK)
#include <linux/stackprotector.h>

unsigned long __stack_chk_guard __ro_after_init __attribute__((visibility("hidden")));

__attribute__((no_stack_protector)) void __init hui_setup_stack_chk_guard(void) {
    unsigned long canary;
    get_random_bytes(&canary, sizeof(canary));
    canary ^= LINUX_VERSION_CODE;
    canary &= CANARY_MASK;
    __stack_chk_guard = canary;
}
#endif

int __init hui_stack_init(void) {
    // 初始化栈保护，防止恶意溢出导致内核 Panic
#if defined(CONFIG_STACKPROTECTOR) && defined(CONFIG_ARM64) && defined(MODULE) && !defined(CONFIG_STACKPROTECTOR_PER_TASK)
    hui_setup_stack_chk_guard();
#endif
    pr_info("HUI Stack: Stack guard protection initialized\n");
    return 0;
}

void __exit hui_stack_exit(void) {
}
