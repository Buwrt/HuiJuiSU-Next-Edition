#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/fs.h>
#include <linux/uaccess.h>
#include <linux/slab.h>

// 这是一个极简的配置结构体，App 可以通过 IOCTL 动态下发这些参数
struct hui_runtime_config {
    int enable_boost;
    int enable_antibrush;
    int enable_stealth;
    int thermal_limit;
};

static struct hui_runtime_config global_config = {
    .enable_boost = 1,
    .enable_antibrush = 1,
    .enable_stealth = 1,
    .thermal_limit = 45000, // 45 度
};

// 供外部其他模块调用的只读接口
int hui_get_config_boost(void) { return global_config.enable_boost; }
int hui_get_config_stealth(void) { return global_config.enable_stealth; }
EXPORT_SYMBOL_GPL(hui_get_config_boost);
EXPORT_SYMBOL_GPL(hui_get_config_stealth);

// 接收从用户态 Daemon 传过来的配置
int hui_update_config(void __user *user_ptr) {
    struct hui_runtime_config new_cfg;
    
    if (copy_from_user(&new_cfg, user_ptr, sizeof(new_cfg))) {
        return -EFAULT;
    }
    
    global_config = new_cfg;
    pr_info("HUI Config: Dynamic settings updated from userspace\n");
    return 0;
}
EXPORT_SYMBOL_GPL(hui_update_config);

int __init hui_config_init(void) {
    pr_info("HUI Config: Runtime policy manager initialized\n");
    return 0;
}

void __exit hui_config_exit(void) {
}
