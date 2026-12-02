#include <linux/module.h>
#include <linux/miscdevice.h>
#include <linux/fs.h>
#include <linux/uaccess.h>
#include <linux/slab.h>

#define HUI_IOC_MAGIC 'H'
#define HUI_CMD_GET_STATUS _IOR(HUI_IOC_MAGIC, 1, int)

static long hui_core_ioctl(struct file *file, unsigned int cmd, unsigned long arg) {
    int status = 1; // 1 表示运行正常
    
    if (cmd == HUI_CMD_GET_STATUS) {
        if (copy_to_user((int __user *)arg, &status, sizeof(int))) {
            return -EFAULT;
        }
        return 0;
    }
    return -EINVAL;
}

static const struct file_operations hui_core_fops = {
    .owner = THIS_MODULE,
    .unlocked_ioctl = hui_core_ioctl,
};

static struct miscdevice hui_core_dev = {
    .minor = MISC_DYNAMIC_MINOR,
    .name = "hui_core",
    .fops = &hui_core_fops,
    .mode = 0600,
};

int __init hui_core_init(void) {
    int ret = misc_register(&hui_core_dev);
    if (ret < 0) {
        pr_err("HUI: Failed to register core device\n");
        return ret;
    }
    pr_info("HUI: Core IPC initialized\n");
    return 0;
}

void __exit hui_core_exit(void) {
    misc_deregister(&hui_core_dev);
}
