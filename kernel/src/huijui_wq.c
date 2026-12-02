#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/workqueue.h>
#include <linux/slab.h>
#include <linux/delay.h>

// 创建一个高优先级、无界的内核工作队列
// WQ_HIGHPRI 能确保我们的任务立刻被大核上的 kworker 执行
static struct workqueue_struct *hui_highpri_wq;

struct hui_task_data {
    struct work_struct work;
    int type;
    void *payload;
};

static void hui_async_task_fn(struct work_struct *work) {
    struct hui_task_data *data = container_of(work, struct hui_task_data, work);
    
    // 在这里处理极度耗时的内核任务，比如遍历进程、清理缓存
    switch (data->type) {
        case 1:
            // 比如：触发一次轻量级的内存回收
            pr_debug("HUI WQ: Executing type 1 task asynchronously\n");
            break;
        default:
            break;
    }
    
    kfree(data);
}

// 提供给其他模块调用，将任务丢进高优先级异步队列
void hui_queue_highpri_task(int type) {
    struct hui_task_data *data = kmalloc(sizeof(*data), GFP_ATOMIC);
    if (!data) return;

    INIT_WORK(&data->work, hui_async_task_fn);
    data->type = type;
    
    // 压入高优先级队列，立刻唤醒 kworker
    queue_work(hui_highpri_wq, &data->work);
}
EXPORT_SYMBOL_GPL(hui_queue_highpri_task);

int __init huijui_wq_init(void) {
    // 分配一个高优先级、支持内存回收的工作队列
    hui_highpri_wq = alloc_workqueue("hui_wq", WQ_HIGHPRI | WQ_MEM_RECLAIM | WQ_UNBOUND, 0);
    if (!hui_highpri_wq) {
        pr_err("HUI WQ: Failed to allocate high priority workqueue\n");
        return -ENOMEM;
    }
    pr_info("HUI WQ: High-priority async engine initialized\n");
    return 0;
}

void __exit huijui_wq_exit(void) {
    if (hui_highpri_wq) {
        destroy_workqueue(hui_highpri_wq);
    }
}
