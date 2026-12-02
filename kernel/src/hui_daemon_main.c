#include <sys/stat.h>
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/types.h>
#include <sys/wait.h>

#define HUI_SOCKET_PATH "/dev/socket/hui_daemon"

// 核心业务逻辑：接收 App 的指令，转而通知内核态或直接操作系统节点
void process_command(const char *cmd) {
    int target_pid = 0;
    char action[32] = {0};

    // 解析指令：比如 "BOOST 1234" 或者 "ISOLATE 5678"
    sscanf(cmd, "%s %d", action, &target_pid);

    if (strcmp(action, "BOOST") == 0) {
        printf("[+] HUI Daemon: Received BOOST for PID %d\n", target_pid);
        // 写入 cgroup 和 uclamp 的代码（复用第 43 段逻辑）
        char path[256], pid_str[16];
        snprintf(path, sizeof(path), "/dev/cpuset/top-app/tasks");
        snprintf(pid_str, sizeof(pid_str), "%d", target_pid);
        
        int fd = open(path, O_WRONLY);
        if (fd >= 0) {
            write(fd, pid_str, strlen(pid_str));
            close(fd);
        }
    } else if (strcmp(action, "ISOLATE") == 0) {
        printf("[+] HUI Daemon: Isolating environment for PID %d\n", target_pid);
        // 调用第 44 段的隔离脚本
        char cmd_buf[128];
        snprintf(cmd_buf, sizeof(cmd_buf), "/data/adb/hui/hui_mount_isolate.sh %d &", target_pid);
        system(cmd_buf);
    }
}

int main() {
    int server_fd, client_fd;
    struct sockaddr_un addr;
    char buffer[256];

    // 1. 创建 Unix Domain Socket (Android 标准通信方式)
    server_fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (server_fd < 0) {
        perror("[-] Socket creation failed");
        return 1;
    }

    memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    strncpy(addr.sun_path, HUI_SOCKET_PATH, sizeof(addr.sun_path) - 1);

    unlink(HUI_SOCKET_PATH);

    if (bind(server_fd, (struct sockaddr*)&addr, sizeof(addr)) < 0) {
        perror("[-] Bind failed");
        return 1;
    }

    // 2. 修改权限，让 App 可以连接
    chmod(HUI_SOCKET_PATH, 0666);

    listen(server_fd, 5);
    printf("[+] HUI Daemon Started. Listening on %s\n", HUI_SOCKET_PATH);

    // 3. 死循环接收指令
    while (1) {
        client_fd = accept(server_fd, NULL, NULL);
        if (client_fd < 0) continue;

        memset(buffer, 0, sizeof(buffer));
        int bytes = read(client_fd, buffer, sizeof(buffer) - 1);
        if (bytes > 0) {
            process_command(buffer);
        }
        close(client_fd);
    }

    return 0;
}
