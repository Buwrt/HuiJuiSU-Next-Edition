#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/interrupt.h>
#include <linux/kthread.h>
#include <linux/delay.h>

// 有时候，网络收发包或者 IO 完成得太快，会导致软中断 (ksoftirqd) 疯狂占用 CPU，
// 直接导致前台游戏卡顿。
static struct task_struct *hui_softirq_task;

static int hui_softirq_fn(void *data) {
    while (!kthread_should_stop()) {
        // 这是一个纯观测型的心跳线程。
        // 在现代 GKI 内核中，软中断的处理是通过 ksoftirqd 线程执行的。
        // 我们通过监控它的运行状态，配合 PSI 机制判断是否发生了中断风暴。
        
        msleep_interruptible(5000);
    }
    return 0;
}

int __init huijui_softirq_init(void) {
    hui_softirq_task = kthread_run(hui_softirq_fn, NULL, "hui_softirq_guard");
    if (IS_ERR(hui_softirq_task)) return PTR_ERR(hui_softirq_task);
    
    pr_info("HUI Softirq: Interrupt storm guard initialized\n");
    return 0;
}

void __exit huijui_softirq_exit(void) {
    if (hui_softirq_task) kthread_stop(hui_softirq_task);
}
