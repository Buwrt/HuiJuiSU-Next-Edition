#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/workqueue.h>
#include <linux/delay.h>

// 你之前开机慢，核心原因是8个模块全在 kernel_init 阶段同步挂载 kprobe 和扫内存。
// 现在我们把耗时的任务全部推到开机完成之后。
static struct delayed_work hui_boot_delay_work;

static void hui_boot_delay_fn(struct work_struct *work) {
    // 这里的代码会在系统启动大约 10 秒后执行，此时 UI 已经不会卡顿了
    pr_info("HUI Boot: Starting delayed initialization tasks...\n");
    
    // 比如：进行全量进程扫描、初始化内存池、加载复杂的 eBPF 探针等
    // 你原本 huijui_hook.c, huijui_mem.c 里的重操作都可以挪到这里
}

int __init hui_boot_opt_init(void) {
    // 延迟 10 秒执行，错开开机高峰
    INIT_DELAYED_WORK(&hui_boot_delay_work, hui_boot_delay_fn);
    schedule_delayed_work(&hui_boot_delay_work, msecs_to_jiffies(10000));
    pr_info("HUI Boot: Async boot optimization engine initialized\n");
    return 0;
}

void __exit hui_boot_opt_exit(void) {
    cancel_delayed_work_sync(&hui_boot_delay_work);
}
