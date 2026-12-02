#!/bin/bash

echo "🚀 开始编译 HUI 纯血内核模块..."

# 使用你环境里的 clang 和 GKI 源码树
export PATH="/usr/lib/llvm-21/bin:$PATH"
make -C ~/gki-src/common-android16-6.12 M=$PWD ARCH=arm64 LLVM=1 LLVM_IAS=1 CC=clang CROSS_COMPILE=aarch64-linux-gnu- KBUILD_MODPOST_WARN=1 modules -j$(nproc)

if [ -f "hui_all.ko" ]; then
    echo "✅ 编译成功: hui_all.ko"
    echo "此脚本只构建内核模块，不会验证启动镜像的设备型号、槽位或 AVB 状态。"
    echo "不要按通用命令直接刷写；先使用受保护的设备端工作流完成镜像来源与兼容性检查。"
else
    echo "❌ 编译失败，请检查报错信息！"
fi
