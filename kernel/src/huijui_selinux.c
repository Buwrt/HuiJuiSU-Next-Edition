#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>

// 我们不去强行关闭 SELinux，我们只监控是谁在拒绝我们
static struct kprobe kp_avc;

static int handler_pre_avc(struct kprobe *p, struct pt_regs *regs) {
    // 当系统发生 avc: denied 时，打印出来
    // 在真实生产环境中，你会把这里的数据推给用户态，用户态再下发修补策略
    pr_info_ratelimited("HUI Audit: SELinux denial occurred for process %s (PID %d)\n",
                        current->comm, current->pid);
    return 0;
}

int __init huijui_selinux_init(void) {
    // 拦截 avc_audit 或 slow_avc_audit
    kp_avc.symbol_name = "slow_avc_audit";
    kp_avc.pre_handler = handler_pre_avc;
    
    if (register_kprobe(&kp_avc) < 0) {
        pr_err("HUI: Failed to register SELinux monitor (ignored)\n");
        // 不阻断开机
        return 0; 
    }
    pr_info("HUI: SELinux audit monitor initialized\n");
    return 0;
}

void __exit huijui_selinux_exit(void) {
    if (kp_avc.addr) unregister_kprobe(&kp_avc);
}
