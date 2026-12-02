#!/bin/bash
set -e

echo "======================================================"
echo "🚀 HUI 纯血管理器 - 核心构建启动 (跳过预检直捣黄龙)"
echo "======================================================"

# 1. 直接编译内核模块 (Kbuild 会自动做最严格的语法检查)
echo "🔨 [1/3] 开始编译 LKM (hui_all.ko)..."
export PATH="/usr/lib/llvm-21/bin:$PATH"

# 注意：把这里的源码树路径替换成你真正在用的那个版本
make -C ~/gki-src/common-android16-6.12 M=$PWD ARCH=arm64 LLVM=1 LLVM_IAS=1 CC=clang CROSS_COMPILE=aarch64-linux-gnu- KBUILD_MODPOST_WARN=1 modules -j$(nproc)

if [ ! -f "hui_all.ko" ]; then
    echo "❌ 编译失败！请检查上方的报错信息。"
    exit 1
fi

# 2. 编译用户态 Daemon
echo "🔨 [2/3] 编译守护进程 (hui_daemon)..."
aarch64-linux-gnu-gcc hui_daemon_main.c -o hui_daemon -static

# 3. 打包 ZIP
echo "📦 [3/3] 正在构建最终刷机包..."
if [ -f "./build_release.sh" ]; then
    ./build_release.sh
else
    echo "❌ 找不到 build_release.sh！"
    exit 1
fi

echo "======================================================"
echo "🎉 HUI 纯血管理器编译打包完成！"
echo "👉 产物：hui_manager.zip"
echo "======================================================"
