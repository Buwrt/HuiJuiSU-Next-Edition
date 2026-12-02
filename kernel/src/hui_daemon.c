#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/socket.h>
#include <linux/netlink.h>

#define NETLINK_HUI_FAMILY 28
#define MAX_PAYLOAD 1024

int main() {
    struct sockaddr_nl src_addr, dest_addr;
    struct nlmsghdr *nlh = NULL;
    struct iovec iov;
    int sock_fd, ret;
    struct msghdr msg;

    // 1. 创建 Netlink Socket
    sock_fd = socket(PF_NETLINK, SOCK_RAW, NETLINK_HUI_FAMILY);
    if (sock_fd < 0) {
        perror("[-] Failed to create netlink socket");
        return -1;
    }

    memset(&src_addr, 0, sizeof(src_addr));
    src_addr.nl_family = AF_NETLINK;
    src_addr.nl_pid = getpid(); // 使用当前进程 PID 作为标识
    src_addr.nl_groups = 0;

    if (bind(sock_fd, (struct sockaddr *)&src_addr, sizeof(src_addr)) < 0) {
        perror("[-] Failed to bind netlink socket");
        close(sock_fd);
        return -1;
    }

    memset(&dest_addr, 0, sizeof(dest_addr));
    dest_addr.nl_family = AF_NETLINK;
    dest_addr.nl_pid = 0; // 0 表示发送给内核
    dest_addr.nl_groups = 0;

    // 2. 准备发送给内核的握手消息
    nlh = (struct nlmsghdr *)malloc(NLMSG_SPACE(MAX_PAYLOAD));
    memset(nlh, 0, NLMSG_SPACE(MAX_PAYLOAD));
    nlh->nlmsg_len = NLMSG_SPACE(MAX_PAYLOAD);
    nlh->nlmsg_pid = getpid();
    nlh->nlmsg_flags = 0;
    strcpy(NLMSG_DATA(nlh), "HUI_DAEMON_HELLO");

    iov.iov_base = (void *)nlh;
    iov.iov_len = nlh->nlmsg_len;
    memset(&msg, 0, sizeof(msg));
    msg.msg_name = (void *)&dest_addr;
    msg.msg_namelen = sizeof(dest_addr);
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;

    printf("[+] Sending handshake to kernel...\n");
    sendmsg(sock_fd, &msg, 0);

    // 3. 循环接收内核发来的事件（比如发现外挂扫描）
    printf("[+] HUI Daemon running. Waiting for kernel events...\n");
    while (1) {
        ret = recvmsg(sock_fd, &msg, 0);
        if (ret < 0) {
            perror("[-] Failed to receive message");
            break;
        }
        
        nlh = (struct nlmsghdr *)iov.iov_base;
        printf("[Kernel Event] Type: %d, Data: %s\n", nlh->nlmsg_type, (char *)NLMSG_DATA(nlh));

        // 根据事件类型做处理，比如：
        // if (nlh->nlmsg_type == 1) { printf("发现扫描，触发防御！\n"); }
    }

    free(nlh);
    close(sock_fd);
    return 0;
}
