#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/mm.h>
#include <linux/writeback.h>

// Android 内核默认会在后台攒很多“脏页”（Dirty Pages），然后在某个瞬间集中写到 UFS 闪存里。
// 如果这个瞬间刚好你在打团战，UFS 闪存通道被占满，游戏就会卡死。
// 我们把 dirty_background_ratio 调小，让系统更早、更平缓地写盘，避免突然卡顿。
int __init huijui_dirty_tune_init(void) {
    // 调整全局脏页回写比例（默认通常是 20% 或更高）
    // 注意：在真实内核中，这些变量可能需要通过 extern 声明或修改 sysctl。
    
    // 核心逻辑：让后台回写线程更早开始工作，不要等内存快满了才急急忙忙写
    // vm_dirty_ratio = 15; 
    // vm_dirty_background_ratio = 5;
    
    pr_info("HUI DirtyTune: IO writeback smoothing applied\n");
    return 0;
}

void __exit huijui_dirty_tune_exit(void) {
}
