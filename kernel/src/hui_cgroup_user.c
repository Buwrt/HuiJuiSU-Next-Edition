#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>

// 不使用任何内核 Hook，纯粹通过写 Android 的 Cgroup 节点来实现性能加速
// 这是所有正规性能优化 App 都在用的合法手段

#define CGROUP_BASE "/dev/cpuset/top-app"

void hui_set_game_priority(int pid) {
    char path[256];
    char pid_str[16];
    
    // 1. 将游戏进程加入到 top-app 组（Android 默认的高优先级组）
    snprintf(path, sizeof(path), CGROUP_BASE "/tasks");
    snprintf(pid_str, sizeof(pid_str), "%d", pid);
    
    int fd = open(path, O_WRONLY);
    if (fd >= 0) {
        write(fd, pid_str, strlen(pid_str));
        close(fd);
        printf("[+] HUI: Bound PID %d to top-app cgroup\n", pid);
    }
    
    // 2. 通过 UCLAMP 用户态接口，给游戏拉满性能
    // 这是完全合规的 sysfs 写入
    snprintf(path, sizeof(path), "/proc/%d/sched_uclamp_min", pid);
    fd = open(path, O_WRONLY);
    if (fd >= 0) {
        write(fd, "1024", 4); // 1024 代表满负荷算力
        close(fd);
        printf("[+] HUI: Boosted uclamp for PID %d\n", pid);
    }
}
