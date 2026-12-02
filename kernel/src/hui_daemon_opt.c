#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <fcntl.h>
#include <string.h>

// 这是给你的守护进程用的用户态核心逻辑，配合内核的 /proc/hui_heartbeat 使用。

int hui_check_kernel_health() {
    char buffer[128];
    int fd = open("/proc/hui_heartbeat", O_RDONLY);
    
    if (fd < 0) {
        printf("[-] HUI Kernel module is DEAD or not loaded!\n");
        return -1;
    }

    int bytes = read(fd, buffer, sizeof(buffer) - 1);
    close(fd);

    if (bytes > 0) {
        buffer[bytes] = '\0';
        if (strstr(buffer, "STATUS: OK")) {
            return 1; // 内核状态良好
        } else {
            printf("[!] HUI Kernel module status anomaly: %s\n", buffer);
            return 0;
        }
    }
    return -1;
}

// 结合之前的逻辑，游戏启动时直接下发 Boost 指令
void hui_game_launch_boost(int pid) {
    // 1. 检查内核存活
    if (hui_check_kernel_health() != 1) {
        printf("[-] Kernel disconnected, skipping boost.\n");
        return;
    }
    
    // 2. 用户态写 Cgroup (合规)
    char path[256], pid_str[16];
    snprintf(path, sizeof(path), "/dev/cpuset/top-app/tasks");
    snprintf(pid_str, sizeof(pid_str), "%d", pid);
    int fd = open(path, O_WRONLY);
    if (fd >= 0) {
        write(fd, pid_str, strlen(pid_str));
        close(fd);
    }
    
    printf("[+] HUI Daemon: Game PID %d boosted successfully.\n", pid);
}
