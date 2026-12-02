#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/slab.h>
#include <linux/mempool.h>
#include <linux/gfp.h>
#include <linux/workqueue.h>

// 为了避免内核在内存紧张时触发 OOM 或者直接回收（造成严重卡顿），
// 我们预先创建一个专用的 Slab 缓存和 Mempool（内存池）。
// 当我们的 Daemon 或 Hook 需要高频分配小对象时，直接从池子里拿，速度极快。
static struct kmem_cache *hui_mem_cache = NULL;
static mempool_t *hui_mem_pool = NULL;
#define HUI_POOL_MIN_NR 64

// 我们自己的结构体，大小为 256 字节，适合装事件和性能数据
struct hui_event_node {
    struct list_head list;
    int event_type;
    char data[240]; 
};

struct hui_event_node *hui_alloc_event(void) {
    struct hui_event_node *node;
    // 从内存池分配，如果内存极度紧张，会使用预留的保底内存
    node = mempool_alloc(hui_mem_pool, GFP_ATOMIC);
    if (node) {
        memset(node, 0, sizeof(*node));
    }
    return node;
}
EXPORT_SYMBOL_GPL(hui_alloc_event);

void hui_free_event(struct hui_event_node *node) {
    if (node) mempool_free(node, hui_mem_pool);
}
EXPORT_SYMBOL_GPL(hui_free_event);

int __init huijui_mem_init(void) {
    // 1. 创建一个专属的 Slab 缓存
    hui_mem_cache = kmem_cache_create("hui_event_cache", sizeof(struct hui_event_node), 0, SLAB_HWCACHE_ALIGN, NULL);
    if (!hui_mem_cache) {
        pr_err("HUI Mem: Failed to create slab cache\n");
        return -ENOMEM;
    }

    // 2. 创建内存池，保证至少有 64 个对象在池子里待命
    hui_mem_pool = mempool_create(HUI_POOL_MIN_NR, mempool_alloc_slab, mempool_free_slab, hui_mem_cache);
    if (!hui_mem_pool) {
        pr_err("HUI Mem: Failed to create mempool\n");
        kmem_cache_destroy(hui_mem_cache);
        return -ENOMEM;
    }

    pr_info("HUI Mem: High-speed memory pool initialized (64 objs pre-allocated)\n");
    return 0;
}

void __exit huijui_mem_exit(void) {
    if (hui_mem_pool) mempool_destroy(hui_mem_pool);
    if (hui_mem_cache) kmem_cache_destroy(hui_mem_cache);
    pr_info("HUI Mem: Memory pool destroyed\n");
}
