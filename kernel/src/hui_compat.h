#ifndef __HUI_COMPAT_H
#define __HUI_COMPAT_H

#include <linux/version.h>
#include <linux/sched.h>

// 处理 task_struct 在不同内核版本中的差异
#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 1, 0)
#define HUI_TASK_PRIO(task) ((task)->prio)
#else
#define HUI_TASK_PRIO(task) ((task)->static_prio)
#endif

// 处理内核文件读取 API 的变化
#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 10, 0)
#define HUI_KERNEL_READ(fp, buf, count, pos) kernel_read(fp, buf, count, pos)
#else
#define HUI_KERNEL_READ(fp, buf, count, pos) vfs_read(fp, buf, count, pos)
#endif

// 获取进程 comm（名字）的安全宏
#define HUI_GET_COMM(task) ((task)->comm)

#endif // __HUI_COMPAT_H
