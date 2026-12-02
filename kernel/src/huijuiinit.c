#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/wait.h>

int main() {
    mkdir("/proc", 0755);
    mount("proc", "/proc", "proc", 0, NULL);
    mkdir("/sys", 0755);
    mount("sysfs", "/sys", "sysfs", 0, NULL);

    // 强行加载 HUI 核心
    system("/force_insmod /hui_all.ko");

    if (fork() == 0) {
        system("/huijuisud &");
        exit(0);
    }

    // 将控制权交还系统
    unlink("/init");
    symlink("/system/bin/init", "/init");
    execl("/system/bin/init", "/system/bin/init", NULL);
    return 1;
}
