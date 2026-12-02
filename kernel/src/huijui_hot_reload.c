#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kobject.h>
#include <linux/sysfs.h>
#include <linux/string.h>

// 我们用 sysfs 暴露一个节点：/sys/kernel/hui/dynamic_config
// 你的 App 或 Daemon 只要往这个节点 echo 数据，内核立刻改变行为，不用重启！
static char current_game_pkg[128] = "com.tencent.tmgp.sgame";
static int current_thermal_limit = 45000;

static ssize_t hui_game_pkg_store(struct kobject *kobj, struct kobj_attribute *attr, const char *buf, size_t count) {
    // 拦截传入的字符串，更新目标游戏
    if (count >= sizeof(current_game_pkg)) return -EINVAL;
    strncpy(current_game_pkg, buf, count);
    current_game_pkg[count] = '\0';
    
    // 去除换行符
    if (current_game_pkg[count - 1] == '\n') current_game_pkg[count - 1] = '\0';
    
    pr_info("HUI HotReload: Game package updated to [%s] without reboot!\n", current_game_pkg);
    return count;
}

static ssize_t hui_game_pkg_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf) {
    return sprintf(buf, "%s\n", current_game_pkg);
}

static ssize_t hui_thermal_limit_store(struct kobject *kobj, struct kobj_attribute *attr, const char *buf, size_t count) {
    int val;
    if (kstrtoint(buf, 10, &val) == 0) {
        current_thermal_limit = val;
        pr_info("HUI HotReload: Thermal limit updated to %d\n", val);
        return count;
    }
    return -EINVAL;
}

static ssize_t hui_thermal_limit_show(struct kobject *kobj, struct kobj_attribute *attr, char *buf) {
    return sprintf(buf, "%d\n", current_thermal_limit);
}

static struct kobj_attribute game_pkg_attr = __ATTR(game_pkg, 0644, hui_game_pkg_show, hui_game_pkg_store);
static struct kobj_attribute thermal_limit_attr = __ATTR(thermal_limit, 0644, hui_thermal_limit_show, hui_thermal_limit_store);

static struct kobject *hui_hot_reload_kobj;

int __init huijui_hot_reload_init(void) {
    hui_hot_reload_kobj = kobject_create_and_add("hui", kernel_kobj);
    if (!hui_hot_reload_kobj) return -ENOMEM;

    if (sysfs_create_file(hui_hot_reload_kobj, &game_pkg_attr.attr) ||
        sysfs_create_file(hui_hot_reload_kobj, &thermal_limit_attr.attr)) {
        kobject_put(hui_hot_reload_kobj);
        return -ENOMEM;
    }
    
    pr_info("HUI HotReload: Sysfs dynamic config registered\n");
    return 0;
}

void __exit huijui_hot_reload_exit(void) {
    if (hui_hot_reload_kobj) {
        sysfs_remove_file(hui_hot_reload_kobj, &game_pkg_attr.attr);
        sysfs_remove_file(hui_hot_reload_kobj, &thermal_limit_attr.attr);
        kobject_put(hui_hot_reload_kobj);
    }
}
