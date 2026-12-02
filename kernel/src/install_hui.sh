#!/system/bin/sh
# HUI 安装脚本 - 解决模块加载被拒的问题

MODULE_DIR="/data/adb/hui"
KO_FILE="hui_all.ko"

# 1. 创建目录
mkdir -p $MODULE_DIR
chmod 0755 $MODULE_DIR

# 2. 复制模块到目标目录
cp /data/local/tmp/$KO_FILE $MODULE_DIR/
chmod 0644 $MODULE_DIR/$KO_FILE
chown root:root $MODULE_DIR/$KO_FILE

# 3. 【关键】修复 SELinux 上下文，防止 insmod 时被 Denied
# 将文件伪装成系统原厂文件
chcon u:object_r:system_file:s0 $MODULE_DIR/$KO_FILE
chcon u:object_r:system_file:s0 $MODULE_DIR

# 4. 尝试加载模块 (在 init 早期执行)
insmod $MODULE_DIR/$KO_FILE

# 5. 启动用户态守护进程
if [ -f "$MODULE_DIR/hui_daemon" ]; then
    chmod 0755 $MODULE_DIR/hui_daemon
    chcon u:object_r:system_file:s0 $MODULE_DIR/hui_daemon
    $MODULE_DIR/hui_daemon &
fi

echo "HUI Install Completed."
