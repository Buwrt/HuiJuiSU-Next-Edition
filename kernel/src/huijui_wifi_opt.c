#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/netdevice.h>
#include <linux/rtnetlink.h>
#include <linux/workqueue.h>

// Wi-Fi 打游戏卡 460，很多时候是因为内核启用了包聚合（GRO/GSO）来省电，
// 导致小包（游戏操作指令）被延迟发送。
static struct delayed_work hui_wifi_work;

static void hui_wifi_opt_fn(struct work_struct *work) {
    struct net_device *dev;

    rtnl_lock();
    // 遍历所有的网络设备
    for_each_netdev(&init_net, dev) {
        // 找到 Wi-Fi 设备（通常以 wlan 或 wl 开头）
        if (strncmp(dev->name, "wlan", 4) == 0 || strncmp(dev->name, "wl", 2) == 0) {
            // 关闭不必要的特性，以降低延迟
            // dev->features &= ~NETIF_F_GRO; // 视具体驱动而定，一般不建议直接关
            // 调整队列长度
            if (dev->tx_queue_len < 1000) {
                dev->tx_queue_len = 1000;
            }
            pr_info("HUI WiFi: Tuned network queue for %s\n", dev->name);
        }
    }
    rtnl_unlock();

    schedule_delayed_work(&hui_wifi_work, msecs_to_jiffies(300000)); // 5分钟校准一次
}

int __init huijui_wifi_opt_init(void) {
    INIT_DELAYED_WORK(&hui_wifi_work, hui_wifi_opt_fn);
    schedule_delayed_work(&hui_wifi_work, msecs_to_jiffies(10000));
    pr_info("HUI WiFi: Low latency Wi-Fi optimization initialized\n");
    return 0;
}

void __exit huijui_wifi_opt_exit(void) {
    cancel_delayed_work_sync(&hui_wifi_work);
}
