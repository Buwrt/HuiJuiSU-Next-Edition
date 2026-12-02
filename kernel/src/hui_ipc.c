#include <linux/module.h>
#include <linux/kernel.h>
#include <linux/netlink.h>
#include <linux/skbuff.h>
#include <net/sock.h>
#include <net/net_namespace.h>

#define NETLINK_HUI_FAMILY 28
#define MAX_HUI_PAYLOAD 1024

static struct sock *hui_nl_sock = NULL;
static u32 hui_portid = 0;

// 当内核需要主动通知用户态（例如：发现异常扫描、内存不足、或者注入完成）
void hui_send_event_to_user(int event_type, const char *msg) {
    struct sk_buff *skb;
    struct nlmsghdr *nlh;
    int len = NLMSG_SPACE(MAX_HUI_PAYLOAD);
    
    if (!hui_portid) return;

    skb = alloc_skb(len, GFP_ATOMIC);
    if (!skb) return;

    nlh = nlmsg_put(skb, 0, 0, event_type, MAX_HUI_PAYLOAD, 0);
    memcpy(NLMSG_DATA(nlh), msg, strlen(msg));
    
    // 发送给用户态
    NETLINK_CB(skb).portid = 0;
    NETLINK_CB(skb).dst_group = 0;
    netlink_unicast(hui_nl_sock, skb, hui_portid, MSG_DONTWAIT);
}
EXPORT_SYMBOL_GPL(hui_send_event_to_user);

// 接收用户态发来的指令
static void hui_nl_rcv_msg(struct sk_buff *skb) {
    struct nlmsghdr *nlh = nlmsg_hdr(skb);
    char *payload;

    if (skb->len < NLMSG_HDRLEN) return;
    payload = (char *)NLMSG_DATA(nlh);

    // 如果用户态第一次发消息，记录它的 portid，方便内核主动推送
    if (!hui_portid) {
        hui_portid = nlh->nlmsg_pid; 
    }

    // 这里根据指令做分发表，例如开游戏、关游戏、下发白名单
    pr_info("HUI IPC: Received command from user: %s\n", payload);
    
    // 回收 skb
    kfree_skb(skb);
}

int __init hui_ipc_init(void) {
    struct netlink_kernel_cfg cfg = {
        .input = hui_nl_rcv_msg,
    };

    hui_nl_sock = netlink_kernel_create(&init_net, NETLINK_HUI_FAMILY, &cfg);
    if (!hui_nl_sock) {
        pr_err("HUI IPC: Failed to create netlink socket\n");
        return -ENOMEM;
    }
    pr_info("HUI IPC: Netlink socket initialized\n");
    return 0;
}

void __exit hui_ipc_exit(void) {
    if (hui_nl_sock) {
        netlink_kernel_release(hui_nl_sock);
        hui_nl_sock = NULL;
    }
}
