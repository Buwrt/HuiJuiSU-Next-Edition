#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/proc_fs.h>
#include <linux/seq_file.h>
#include <linux/jiffies.h>

// 我们要在 /proc 下建一个心跳节点。
// 用户态的 Daemon 只要读取这个节点，就能知道内核模块是否正常工作，有没有死机。
static struct proc_dir_entry *hui_heartbeat_entry;
static unsigned long last_heartbeat_jiffies = 0;

static int hui_heartbeat_show(struct seq_file *m, void *v) {
    unsigned long now = jiffies;
    
    // 如果距离上次心跳超过 10 秒，说明系统可能卡过
    if (time_after(now, last_heartbeat_jiffies + 10 * HZ)) {
        seq_printf(m, "STATUS: WARNING_LAG\n");
    } else {
        seq_printf(m, "STATUS: OK\n");
    }
    
    seq_printf(m, "UPTIME: %lu\n", now / HZ);
    seq_printf(m, "VERSION: 1.0.0\n");
    
    last_heartbeat_jiffies = now;
    return 0;
}

static int hui_heartbeat_open(struct inode *inode, struct file *file) {
    last_heartbeat_jiffies = jiffies; // 重置心跳
    return single_open(file, hui_heartbeat_show, NULL);
}

static const struct proc_ops hui_heartbeat_ops = {
    .proc_open = hui_heartbeat_open,
    .proc_read = seq_read,
    .proc_lseek = seq_lseek,
    .proc_release = single_release,
};

int __init hui_heartbeat_init(void) {
    hui_heartbeat_entry = proc_create("hui_heartbeat", 0444, NULL, &hui_heartbeat_ops);
    if (!hui_heartbeat_entry) {
        pr_err("HUI Heartbeat: Failed to create proc entry\n");
        return -ENOMEM;
    }
    last_heartbeat_jiffies = jiffies;
    pr_info("HUI Heartbeat: IPC state machine registered\n");
    return 0;
}

void __exit hui_heartbeat_exit(void) {
    if (hui_heartbeat_entry) {
        remove_proc_entry("hui_heartbeat", NULL);
    }
}
