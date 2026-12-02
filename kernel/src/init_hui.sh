#!/system/bin/sh
# HUI 纯血管理器 - 开机交接脚本
# 核心逻辑：等待 /data 分区挂载完成，设置正确的 SELinux 上下文，再加载模块

# 1. 强制等待系统关键目录就绪
while [ ! -d "/data/adb" ]; do sleep 0.1; done

export PATH=/sbin:/system/sbin:/system/bin:/system/xbin:$PATH

# 2. 准备模块和守护进程
MODULE_PATH="/data/adb/hui/hui_all.ko"
DAEMON_PATH="/data/adb/hui/hui_daemon"

# 3. 检查文件是否存在
if [ ! -f "$MODULE_PATH" ]; then
    echo "HUI: Module file not found at $MODULE_PATH" > /dev/kmsg
    exit 1
fi

# 4. 设置正确的 SELinux 上下文 (核心！否则 insmod 必报 Permission denied)
# 这一步必须要在 enforcing 状态完全生效前或者使用高权限脚本执行
chown root:root "$MODULE_PATH"
chmod 0644 "$MODULE_PATH"
chcon u:object_r:system_file:s0 "$MODULE_PATH"

# 5. 后台加载内核模块 (放到后台加载，不阻塞开机速度)
(
    insmod "$MODULE_PATH"
    if [ $? -eq 0 ]; then
        echo "HUI: Kernel Module loaded successfully" > /dev/kmsg
    else
        echo "HUI: Kernel Module load FAILED!" > /dev/kmsg
    fi
) &

# 6. 等待守护进程文件就绪后拉起
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 1; done

if [ -f "$DAEMON_PATH" ]; then
    chmod 0755 "$DAEMON_PATH"
    chcon u:object_r:system_file:s0 "$DAEMON_PATH"
    "$DAEMON_PATH" &
    echo "HUI: Daemon started" > /dev/kmsg
fi
