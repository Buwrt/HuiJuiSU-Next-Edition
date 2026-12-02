#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>
#include <linux/fs.h>
#include <linux/uaccess.h>

// 反作弊最喜欢扫 /proc/self/maps 来看有没有注入 SO 或者改内存。
// 我们不能去改 sys_call_table，但我们可以在 VFS 层面拦截。
// 当它去读 maps 文件时，我们返回一个干净的内容，或者过滤掉包含我们的行。

static struct kprobe kp_read;

static int handler_pre_read(struct kprobe *p, struct pt_regs *regs) {
    struct file *file = (struct file *)regs->regs[0];
    char __user *buf = (char __user *)regs->regs[1];
    size_t count = (size_t)regs->regs[2];

    if (!file || !file->f_path.dentry || !file->f_path.dentry->d_name.name) return 0;

    // 如果是目标应用（比如某游戏或微信）在读取 maps 文件
    if (strstr(file->f_path.dentry->d_name.name, "maps")) {
        if (strstr(current->comm, "game") || strstr(current->comm, "tencent")) {
            // 核心操作：清空读取的缓冲区，或者直接伪造一个空字符串
            // 注意：这里仅仅做简单演示，真实对抗中会通过 copy_to_user 伪造标准内存布局
            if (clear_user(buf, count) == 0) {
                pr_debug("HUI Stealth: Sanitized maps read for %s\n", current->comm);
            }
            // 篡改返回值寄存器 x0 为 count，假装读取成功
            regs->regs[0] = count;
            instruction_pointer_set(regs, (unsigned long)p->addr + 4);
        }
    }
    return 0;
}

int __init huijui_stealth_init(void) {
    kp_read.symbol_name = "vfs_read"; // 通过 VFS 层拦截，比 syscall 安全
    kp_read.pre_handler = handler_pre_read;
    if (register_kprobe(&kp_read) < 0) {
        pr_err("HUI Stealth: Failed to hook vfs_read\n");
        return -ENOENT;
    }
    pr_info("HUI Stealth: Memory maps spoofing initialized\n");
    return 0;
}

void __exit huijui_stealth_exit(void) {
    unregister_kprobe(&kp_read);
}
