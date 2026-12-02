#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/rcupdate.h>
#include <linux/workqueue.h>

static struct delayed_work hui_rcu_work;

static void hui_rcu_check_fn(struct work_struct *work) {
    // 触发一次强制同步，确保之前遗留的所有 RCU 回调都已经执行完
    // 这能有效清理内存中的僵尸对象，防止长时间运行后的“RCU Stall”
    pr_debug("HUI RCU: Forcing a synchronize_rcu to clear stall risks\n");
    
    // 注意：synchronize_rcu() 会阻塞，所以必须在进程上下文中调用（延迟工作队列刚好合适）
    synchronize_rcu();

    // 每 30 秒跑一次
    schedule_delayed_work(&hui_rcu_work, msecs_to_jiffies(30000));
}

int __init huijui_rcu_init(void) {
    INIT_DELAYED_WORK(&hui_rcu_work, hui_rcu_check_fn);
    schedule_delayed_work(&hui_rcu_work, msecs_to_jiffies(15000));
    pr_info("HUI RCU: RCU stall prevention engine initialized\n");
    return 0;
}

void __exit huijui_rcu_exit(void) {
    cancel_delayed_work_sync(&hui_rcu_work);
}
