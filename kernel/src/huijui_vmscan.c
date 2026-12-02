#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/sched.h>

// 内存直接回收会导致严重的 UI 掉帧。我们监控它，并通知用户态去清理后台
static struct kprobe kp_vmscan;

static int handler_pre_vmscan(struct kprobe *p, struct pt_regs *regs) {
    // 记录哪个进程导致了内存直接回收
    pr_warn_ratelimited("HUI VMS: Direct reclaim triggered by %s (PID: %d)\n", 
                        current->comm, current->pid);
    
    // 这里可以向外抛出一个 Netlink 事件给守护进程，告诉它：“内存不行了，快杀后台！”
    return 0;
}

int __init huijui_vmscan_init(void) {
    // 挂载到直接内存回收的起点，这是导致系统严重卡顿的万恶之源
    kp_vmscan.symbol_name = "mm_vmscan_direct_reclaim_begin";
    kp_vmscan.pre_handler = handler_pre_vmscan;
    
    if (register_kprobe(&kp_vmscan) < 0) {
        pr_err("HUI VMS: Failed to register vmscan monitor\n");
        return -ENOENT;
    }
    pr_info("HUI VMS: Memory pressure monitor initialized\n");
    return 0;
}

void __exit huijui_vmscan_exit(void) {
    unregister_kprobe(&kp_vmscan);
}
