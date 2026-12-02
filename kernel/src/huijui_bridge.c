#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kobject.h>
#include <linux/sysfs.h>
#include <linux/fs.h>

// 在 sysfs 里创建一个节点，让 Daemon 可以读取。
// 这比直接篡改内核信号或强杀进程安全一万倍，而且完全符合内核规范。
static struct kobject *hui_kobj;
static int hui_event_flag = 0;

static ssize_t hui_event_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf) {
    if (hui_event_flag) {
        hui_event_flag = 0; // 读取后清零
        return sprintf(buf, "TRIGGER\n");
    }
    return sprintf(buf, "IDLE\n");
}

static struct kobj_attribute hui_event_attr = __ATTR(event, 0444, hui_event_show, NULL);

// 内核其他模块探测到高危行为时，调用这个函数打个标记
void hui_notify_daemon(void) {
    hui_event_flag = 1;
    sysfs_notify(hui_kobj, NULL, "event");
}
EXPORT_SYMBOL_GPL(hui_notify_daemon);

int __init huijui_bridge_init(void) {
    // 在 /sys/kernel/hui/ 下创建节点
    hui_kobj = kobject_create_and_add("hui", kernel_kobj);
    if (!hui_kobj) return -ENOMEM;

    if (sysfs_create_file(hui_kobj, &hui_event_attr.attr)) {
        kobject_put(hui_kobj);
        return -ENOMEM;
    }
    pr_info("HUI Bridge: Sysfs event node registered\n");
    return 0;
}

void __exit huijui_bridge_exit(void) {
    if (hui_kobj) {
        sysfs_remove_file(hui_kobj, &hui_event_attr.attr);
        kobject_put(hui_kobj);
    }
}
