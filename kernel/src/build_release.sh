#!/bin/bash
set -e

echo "🚀 [1/2] 编译用户态 Daemon..."
aarch64-linux-gnu-gcc hui_daemon_main.c -o hui_daemon -static

echo "🚀 [2/2] 构建多版本刷机包..."
MOD_DIR=".hui_pack"
rm -rf $MOD_DIR hui_manager.zip
mkdir -p $MOD_DIR

# 拷贝 output 里的全版本 .ko
if [ -d "output" ]; then
    cp output/*.ko $MOD_DIR/
else
    echo "❌ 找不到 output 目录，多版本丢失！"
    exit 1
fi

# 拷贝必须的脚本和程序
cp hui_daemon $MOD_DIR/
cp post-fs-data.sh $MOD_DIR/
cp service.sh $MOD_DIR/ 2>/dev/null || true
cp hui_mount_isolate.sh $MOD_DIR/ 2>/dev/null || true
cp hui_antiwipe_mode.sh $MOD_DIR/ 2>/dev/null || true
cp hui_rescue.sh $MOD_DIR/ 2>/dev/null || true

# 写 module.prop
cat << 'PROP' > $MOD_DIR/module.prop
id=hui_manager
name=HUI 纯血性能管理器 (全版本通杀)
version=1.0.0-Ultimate
versionCode=100
author=HuiJui
description=全网首发！支持 Android 12-17。极致性能调度，防误伤，绝不破坏 AVB。
PROP

# 权限
chmod 0755 $MOD_DIR/*.sh

cd $MOD_DIR
zip -r ../hui_manager.zip * > /dev/null
cd ..
echo "✅ 打包完成！成品文件：hui_manager.zip"
