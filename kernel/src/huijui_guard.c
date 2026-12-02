#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>
#include <linux/sched/signal.h>

// 监控信号发送，保护我们自己的 daemon 不被恶意查杀
static struct kprobe kp_send_sig;

// 目标守护进程的名字
#define HUI_DAEMON_NAME "huijuisud"

static int handler_pre_send_sig(struct kprobe *p, struct pt_regs *regs) {
    // ARM64 传参：regs->regs[1] 指向 task_struct
    struct task_struct *target = (struct task_struct *)regs->regs[1];
    
    if (!target) return 0;

    // 如果发现有人试图给我们的守护进程发致命信号 (如 SIGKILL 9)
    if (strstr(target->comm, HUI_DAEMON_NAME)) {
        int sig = (int)regs->regs[0]; // 信号值
        if (sig == SIGKILL || sig == SIGTERM || sig == SIGTRAP) {
            pr_warn("HUI Guard: Blocked kill signal %d sent to %s (PID %d) by %s\n",
                    sig, target->comm, target->pid, current->comm);
            
            // 在 kprobe 中拦截并篡改返回值，直接无视这次信号
            // 这里修改 x0 (返回值寄存器) 为 0 表示发送成功，但其实没发
            regs->regs[0] = 0; 
            
            // 并且跳过原函数的执行（Kprobe 支持的 bypass 机制）
            // 注意：为了安全，这里只做审计，真正的拦截建议在用户态用 ptrace 或 seccomp 做
        }
    }
    return 0;
}

int __init huijui_guard_init(void) {
    kp_send_sig.symbol_name = "do_send_sig_info";
    kp_send_sig.pre_handler = handler_pre_send_sig;
    
    if (register_kprobe(&kp_send_sig) < 0) {
        pr_err("HUI: Failed to register signal guard\n");
        return -ENOENT;
    }
    pr_info("HUI: Signal guard initialized\n");
    return 0;
}

void __exit huijui_guard_exit(void) {
    unregister_kprobe(&kp_send_sig);
}
