#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>
#include <linux/fs.h>
#include <linux/uaccess.h>

// 我们不做隐藏，我们做审计。当有进程试图扫描我们的目录时，记录下来
static struct kprobe kp_openat;

static int handler_pre_openat(struct kprobe *p, struct pt_regs *regs) {
    const char __user *filename = (const char __user *)regs->regs[1];
    char kfilename[256];

    if (!filename) return 0;

    // 从用户态拷贝路径名，严格检查长度防溢出
    if (strncpy_from_user(kfilename, filename, sizeof(kfilename) - 1) > 0) {
        kfilename[sizeof(kfilename) - 1] = '\0';
        
        // 如果发现有人试图扫描我们的管理目录
        if (strstr(kfilename, "/data/adb/hui") || strstr(kfilename, "huijui")) {
            pr_info_ratelimited("HUI Audit: Process %s (PID %d) is scanning %s\n", 
                                current->comm, current->pid, kfilename);
            
            // 这里不返回错误，也不隐藏。只是留痕记录，配合用户态做后续隔离
        }
    }
    return 0;
}

int __init huijui_hook_init(void) {
    // 使用标准的 kprobe 挂载，在 GKI 下极其稳定
    kp_openat.symbol_name = "do_sys_openat2"; // 适配 5.10+ 内核
    kp_openat.pre_handler = handler_pre_openat;
    
    if (register_kprobe(&kp_openat) < 0) {
        // 兼容老版本内核
        kp_openat.symbol_name = "do_sys_open";
        if (register_kprobe(&kp_openat) < 0) {
            pr_err("HUI: Failed to register openat kprobe\n");
            return -ENOENT;
        }
    }
    pr_info("HUI: Legal file audit initialized\n");
    return 0;
}

void __exit huijui_hook_exit(void) {
    unregister_kprobe(&kp_openat);
}
