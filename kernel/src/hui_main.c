// SPDX-License-Identifier: GPL-2.0-only
/* HUI control module. Development Root is an explicit build-time option. */
#include <linux/version.h>
#include <linux/capability.h>
#include <linux/cpu.h>
#include <linux/cpumask.h>
#include <linux/errno.h>
#include <linux/init.h>
#include <linux/kernel.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/pid.h>
#include <linux/proc_fs.h>
#include <linux/sched.h>
#if LINUX_VERSION_CODE >= KERNEL_VERSION(4, 11, 0)
#include <linux/sched/task.h>
#endif
#include <linux/seq_file.h>
#include <linux/slab.h>
#include <linux/spinlock.h>
#include <linux/string.h>
#include <linux/uaccess.h>
#include <linux/utsname.h>

#include "hui_root.h"

#ifdef HUI_ROOT_DEVELOPMENT
#define HUI_PROTOCOL_VERSION "2"
#define HUI_ROOT_PROVIDER "hui-root-dev"
#define HUI_CAPABILITIES "status,affinity,root_dev"
#else
#define HUI_PROTOCOL_VERSION "1"
#define HUI_ROOT_PROVIDER "none"
#define HUI_CAPABILITIES "status,affinity"
#endif
#ifndef HUI_TARGET_KMI
#define HUI_TARGET_KMI "unspecified"
#endif
#ifndef HUI_TARGET_DEVICE
#define HUI_TARGET_DEVICE "generic"
#endif
#define HUI_COMMAND_MAX 256

/* proc_ops arrived in 5.6. Older vendor kernels retain file_operations. */
#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 6, 0)
#define HUI_PROC_OPS proc_ops
#define HUI_PROC_OPEN proc_open
#define HUI_PROC_READ proc_read
#define HUI_PROC_LSEEK proc_lseek
#define HUI_PROC_RELEASE proc_release
#define HUI_PROC_WRITE proc_write
#define HUI_PROC_OWNER
#else
#define HUI_PROC_OPS file_operations
#define HUI_PROC_OPEN open
#define HUI_PROC_READ read
#define HUI_PROC_LSEEK llseek
#define HUI_PROC_RELEASE release
#define HUI_PROC_WRITE write
#define HUI_PROC_OWNER .owner = THIS_MODULE,
#endif

#if LINUX_VERSION_CODE >= KERNEL_VERSION(4, 13, 0)
#define hui_cpus_lock() cpus_read_lock()
#define hui_cpus_unlock() cpus_read_unlock()
#else
#define hui_cpus_lock() get_online_cpus()
#define hui_cpus_unlock() put_online_cpus()
#endif

#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 3, 0)
#define hui_task_cpus_mask(task) (&(task)->cpus_mask)
#else
#define hui_task_cpus_mask(task) (&(task)->cpus_allowed)
#endif

static struct proc_dir_entry *hui_status_entry;
static struct proc_dir_entry *hui_boost_entry;
/* Legacy heartbeat key: the last successful request, not a live task handle. */
static pid_t current_game_pid;
/* Serializes HUI writers across the affinity snapshot and sleeping setter. */
static DEFINE_MUTEX(hui_affinity_lock);

static int hui_status_show(struct seq_file *m, void *unused)
{
    seq_puts(m, "STATUS: OK\nMODE: HUI\nPROTOCOL: " HUI_PROTOCOL_VERSION "\n");
    seq_puts(m, "CAPABILITIES: " HUI_CAPABILITIES "\nROOT_PROVIDER: " HUI_ROOT_PROVIDER "\n");
    seq_printf(m, "KERNEL_RELEASE: %s\n", utsname()->release);
    seq_puts(m, "TARGET_KMI: " HUI_TARGET_KMI "\n");
    seq_puts(m, "TARGET_DEVICE: " HUI_TARGET_DEVICE "\n");
    seq_printf(m, "BOOSTING_PID: %d\n", READ_ONCE(current_game_pid));
    return 0;
}

static int hui_status_open(struct inode *inode, struct file *file)
{
    return single_open(file, hui_status_show, NULL);
}

static const struct HUI_PROC_OPS hui_status_ops = {
    HUI_PROC_OWNER
    .HUI_PROC_OPEN = hui_status_open,
    .HUI_PROC_READ = seq_read,
    .HUI_PROC_LSEEK = seq_lseek,
    .HUI_PROC_RELEASE = single_release,
};

/* Accept one "<pid> <cpu-list>" command with an optional final LF.
 * Requests must be a subset of the task's lock-protected affinity snapshot.
 * HUI requests are serialized. An external taskset/cpuset writer can still
 * change affinity after that snapshot; the exported setter has no atomic
 * compare-and-set interface. Task references are held across its sleeping call.
 */
static ssize_t hui_boost_write(struct file *file, const char __user *ubuf,
                               size_t count, loff_t *ppos)
{
    char *buffer, *cursor, *pid_string;
    cpumask_var_t mask, allowed;
    struct task_struct *task;
    struct pid *pid;
    unsigned long irq_flags;
    unsigned int task_flags;
    int pid_value, result;

    if (!capable(CAP_SYS_NICE))
        return -EPERM;
    if (!count || count >= HUI_COMMAND_MAX)
        return -EINVAL;
    buffer = memdup_user_nul(ubuf, count);
    if (IS_ERR(buffer))
        return PTR_ERR(buffer);
    /* Neither a NUL suffix nor a second line may be silently discarded. */
    if (memchr(buffer, '\0', count)) {
        result = -EINVAL;
        goto free_buffer;
    }
    if (buffer[count - 1] == '\n')
        buffer[count - 1] = '\0';
    if (strchr(buffer, '\n') || strchr(buffer, '\r')) {
        result = -EINVAL;
        goto free_buffer;
    }
    cursor = strim(buffer);
    pid_string = strsep(&cursor, " \t");
    result = kstrtoint(pid_string, 10, &pid_value);
    if (result || pid_value <= 0 || !cursor || !*skip_spaces(cursor)) {
        result = -EINVAL;
        goto free_buffer;
    }
    if (!zalloc_cpumask_var(&mask, GFP_KERNEL)) {
        result = -ENOMEM;
        goto free_buffer;
    }
    if (!alloc_cpumask_var(&allowed, GFP_KERNEL)) {
        result = -ENOMEM;
        goto free_mask;
    }
    result = cpulist_parse(strim(cursor), mask);
    if (result)
        goto free_allowed;
    pid = find_get_pid(pid_value);
    if (!pid) {
        result = -ESRCH;
        goto free_allowed;
    }
    task = get_pid_task(pid, PIDTYPE_PID);
    put_pid(pid);
    if (!task) {
        result = -ESRCH;
        goto free_allowed;
    }
    result = mutex_lock_interruptible(&hui_affinity_lock);
    if (result)
        goto put_task;
    hui_cpus_lock();
    /* The logical affinity mask is stable under pi_lock. cpus_ptr can instead
     * refer to a temporary one-CPU migration-disable mask. Never retain either
     * spinlock while set_cpus_allowed_ptr() can block and migrate a task.
     */
    raw_spin_lock_irqsave(&task->pi_lock, irq_flags);
    task_flags = READ_ONCE(task->flags);
    cpumask_copy(allowed, hui_task_cpus_mask(task));
    raw_spin_unlock_irqrestore(&task->pi_lock, irq_flags);
    /* Reject unavailable CPUs instead of silently selecting other CPUs. */
    if (task_flags & PF_EXITING) {
        result = -ESRCH;
    } else if (task_flags & (PF_KTHREAD | PF_NO_SETAFFINITY)) {
        result = -EPERM;
    } else if (cpumask_empty(mask) || !cpumask_subset(mask, cpu_active_mask) ||
               !cpumask_subset(mask, allowed)) {
        result = -EINVAL;
    } else {
        result = set_cpus_allowed_ptr(task, mask);
        if (!result)
            WRITE_ONCE(current_game_pid, pid_value);
    }
    hui_cpus_unlock();
    mutex_unlock(&hui_affinity_lock);
put_task:
    put_task_struct(task);
free_allowed:
    free_cpumask_var(allowed);
free_mask:
    free_cpumask_var(mask);
free_buffer:
    kfree(buffer);
    return result ? result : count;
}

static const struct HUI_PROC_OPS hui_boost_ops = {
    HUI_PROC_OWNER
    .HUI_PROC_WRITE = hui_boost_write,
};

static int __init hui_init(void)
{
    int result;
    hui_status_entry = proc_create("hui_heartbeat", 0444, NULL, &hui_status_ops);
    if (!hui_status_entry)
        return -ENOMEM;
    hui_boost_entry = proc_create("hui_boost", 0200, NULL, &hui_boost_ops);
    if (!hui_boost_entry) {
        proc_remove(hui_status_entry);
        hui_status_entry = NULL;
        return -ENOMEM;
    }
    result = hui_root_init();
    if (result) {
        proc_remove(hui_boost_entry);
        proc_remove(hui_status_entry);
        return result;
    }
    pr_info("HUI: LKM protocol " HUI_PROTOCOL_VERSION " loaded (root provider: " HUI_ROOT_PROVIDER ")\n");
    return 0;
}

static void __exit hui_exit(void)
{
    hui_root_exit();
    proc_remove(hui_boost_entry);
    proc_remove(hui_status_entry);
}

module_init(hui_init);
module_exit(hui_exit);
MODULE_LICENSE("GPL");
MODULE_AUTHOR("HuiJuiSU contributors");
MODULE_DESCRIPTION("HUI control; explicit optional development Root backend");
#ifdef HUI_ROOT_DEVELOPMENT
MODULE_VERSION("2.0.0-dev");
MODULE_INFO(hui_root_abi, "2");
MODULE_INFO(hui_root_development, "1");
#else
MODULE_VERSION("1.0.0");
#endif
MODULE_INFO(hui_mode, "HUI");
MODULE_INFO(hui_protocol, HUI_PROTOCOL_VERSION);
MODULE_INFO(hui_root_provider, HUI_ROOT_PROVIDER);
MODULE_INFO(hui_capabilities, HUI_CAPABILITIES);
MODULE_INFO(hui_target_kmi, HUI_TARGET_KMI);

MODULE_INFO(hui_target_device, HUI_TARGET_DEVICE);
