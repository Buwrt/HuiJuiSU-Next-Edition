#!/bin/bash
# HUI 模块一键打包脚本

set -e
MOD_NAME="hui_manager"
ZIP_NAME="${MOD_NAME}.zip"
TMP_DIR=".hui_pack"

echo "[*] 清理工作区..."
rm -rf $TMP_DIR $ZIP_NAME
mkdir -p $TMP_DIR/META-INF/com/google/android/update-binary
mkdir -p $TMP_DIR/META-INF/com/google/android/updater-script
mkdir -p $TMP_DIR/system/etc

# 1. 写入模块描述
cat << 'PROP' > $TMP_DIR/module.prop
id=hui_manager
name=HUI 纯血性能与隐身管理器
version=1.0.0
versionCode=100
author=HuiJui
description=基于纯正的 LKM 与 用户态隔离，提供极致帧率、功耗优化与安全环境隔离。
PROP

# 2. 拷贝编译好的内核模块和可执行文件
echo "[*] 拷贝内核模块与守护进程..."
cp hui_all.ko $TMP_DIR/
cp hui_daemon_main $TMP_DIR/hui_daemon
cp hui_mount_isolate.sh $TMP_DIR/
chmod +x $TMP_DIR/hui_daemon
chmod +x $TMP_DIR/hui_mount_isolate.sh

# 3. 编写 post-fs-data.sh (开机早期加载 LKM)
cat << 'POST' > $TMP_DIR/post-fs-data.sh
#!/system/bin/sh
MODDIR=${0%/*}
# 等待 /data 准备就绪
while [ ! -d "/data/adb" ]; do sleep 0.1; done

# 设置 SELinux 标签
chcon u:object_r:system_file:s0 $MODDIR/hui_all.ko
# 加载内核模块
insmod $MODDIR/hui_all.ko
POST
chmod +x $TMP_DIR/post-fs-data.sh

# 4. 编写 service.sh (开机后期拉起 Daemon)
cat << 'SERV' > $TMP_DIR/service.sh
#!/system/bin/sh
MODDIR=${0%/*}
# 等待系统启动完成
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done

# 配置环境并拉起 Daemon
chmod +x $MODDIR/hui_daemon
chcon u:object_r:system_file:s0 $MODDIR/hui_daemon
$MODDIR/hui_daemon &
SERV
chmod +x $TMP_DIR/service.sh

# 5. 打包为 ZIP
echo "[*] 打包 ZIP..."
cd $TMP_DIR
zip -r ../$ZIP_NAME * > /dev/null
cd ..

echo "✅ 打包完成: $ZIP_NAME"
echo "👉 可以直接在 Magisk/KernelSU/APatch 中刷入此 ZIP！"
