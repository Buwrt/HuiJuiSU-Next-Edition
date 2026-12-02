#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/slab.h>
#include <linux/mm.h>
#include <linux/vmalloc.h>
#include <linux/sched.h>
#include <linux/debugfs.h> // 补上头文件

static struct dentry *hui_mem_debugfs_dir;

static ssize_t hui_mem_pressure_read(struct file *file, char __user *user_buf, size_t count, loff_t *ppos) {
    char buf[128];
    struct sysinfo si;
    int len;
    unsigned long free_pages; // 声明全移到最前面
    unsigned long total_pages;
    int percent;

    si_meminfo(&si);
    free_pages = si.freeram + si.bufferram;
    total_pages = si.totalram;
    percent = (free_pages * 100) / total_pages;

    len = snprintf(buf, sizeof(buf), "Memory Free: %d%%\n", percent);
    return simple_read_from_buffer(user_buf, count, ppos, buf, len);
}

static const struct file_operations hui_mem_fops = {
    .owner = THIS_MODULE,
    .read = hui_mem_pressure_read,
};

int __init huijui_mem_track_init(void) {
    hui_mem_debugfs_dir = debugfs_create_dir("hui_mem", NULL);
    if (!hui_mem_debugfs_dir) return -ENOMEM;
    debugfs_create_file("pressure", 0444, hui_mem_debugfs_dir, NULL, &hui_mem_fops);
    pr_info("HUI MemTrack: Debugfs monitor initialized\n");
    return 0;
}

void __exit huijui_mem_track_exit(void) {
    if (hui_mem_debugfs_dir) debugfs_remove_recursive(hui_mem_debugfs_dir);
}
