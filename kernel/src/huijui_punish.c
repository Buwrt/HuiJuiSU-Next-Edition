#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/workqueue.h>
#include <linux/sched.h>
#include <linux/pid.h>
#include <linux/sched/signal.h>

// 使用工作队列异步处理。绝不阻塞系统。真正合法的“强杀”
static struct workqueue_struct *hui_punish_wq;

struct punish_work {
    struct work_struct work;
    pid_t target_pid;
};

static void hui_do_punish_fn(struct work_struct *work) {
    struct punish_work *pw = container_of(work, struct punish_work, work);
    struct task_struct *task;

    rcu_read_lock();
    task = pid_task(find_vpid(pw->target_pid), PIDTYPE_PID);
    if (task) {
        get_task_struct(task);
        rcu_read_unlock();

        // 发送致命信号
        pr_info("HUI Punish: Dispatching SIGKILL to PID %d (%s)\n", task->pid, task->comm);
        
        struct kernel_siginfo info;
        memset(&info, 0, sizeof(info));
        info.si_signo = SIGKILL;
        info.si_code = SI_KERNEL;
        
        // 安全地下发，不破坏系统稳定性
        do_send_sig_info(SIGKILL, &info, task, PIDTYPE_PID);

        put_task_struct(task);
    } else {
        rcu_read_unlock();
    }
    kfree(pw);
}

// 暴露给其他模块调用的接口
void hui_trigger_punish_async(pid_t pid) {
    struct punish_work *pw = kzalloc(sizeof(*pw), GFP_ATOMIC);
    if (!pw) return;
    INIT_WORK(&pw->work, hui_do_punish_fn);
    pw->target_pid = pid;
    queue_work(hui_punish_wq, &pw->work);
}
EXPORT_SYMBOL_GPL(hui_trigger_punish_async);

int __init huijui_punish_init(void) {
    hui_punish_wq = alloc_workqueue("hui_punish_wq", WQ_UNBOUND | WQ_MEM_RECLAIM, 1);
    if (!hui_punish_wq) return -ENOMEM;
    pr_info("HUI Punish: Asynchronous execution engine initialized\n");
    return 0;
}

void __exit huijui_punish_exit(void) {
    if (hui_punish_wq) {
        flush_workqueue(hui_punish_wq);
        destroy_workqueue(hui_punish_wq);
    }
}
