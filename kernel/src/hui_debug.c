#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/moduleparam.h>

// 暴露参数给 insmod 或 sysfs 使用
// 用法: insmod hui_all.ko debug_level=2
static int debug_level = 0;
module_param(debug_level, int, 0644);
MODULE_PARM_DESC(debug_level, "HUI Debug Level: 0=Error, 1=Info, 2=Debug");

// 提供一个宏给其他模块用，用 pr_info 代替 printk 以避免语法错误
void hui_log(int level, const char *fmt, ...) {
    va_list args;
    char buf[256];
    
    if (level > debug_level) return;

    va_start(args, fmt);
    vsnprintf(buf, sizeof(buf), fmt, args);
    va_end(args);

    if (level == 0) pr_err("HUI: %s", buf);
    else if (level == 1) pr_info("HUI: %s", buf);
    else pr_debug("HUI: %s", buf);
}
EXPORT_SYMBOL_GPL(hui_log);

int __init hui_debug_init(void) {
    pr_info("HUI Debug: Dynamic logging initialized (Level %d)\n", debug_level);
    return 0;
}

void __exit hui_debug_exit(void) {
}
