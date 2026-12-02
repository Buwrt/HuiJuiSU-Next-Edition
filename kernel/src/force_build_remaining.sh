#!/bin/bash

# 只跑漏掉的版本
KMIS=(
    "common-android13-5.15"
    "common-android14-5.15"
    "common-android14-6.1"
    "common-android15-6.6"
)

export PATH="/usr/lib/llvm-21/bin:$PATH"
OUT_DIR="$(pwd)/output"

for kmi in "${KMIS[@]}"; do
    SRC_TREE="$HOME/gki-src/$kmi"
    if [ ! -d "$SRC_TREE" ]; then continue; fi

    VER=$(echo $kmi | grep -oE '[0-9]+\.[0-9]+$')
    
    # 如果已经有了，直接跳过
    if [ -f "$OUT_DIR/hui_${VER}.ko" ]; then continue; fi

    echo "=========================================="
    echo "🔨 暴力编译: $kmi (版本号: $VER)"
    echo "=========================================="
    
    make -C "$SRC_TREE" M="$PWD" clean > /dev/null 2>&1 || true
    
    # 允许报错继续跑，不强退
    make -C "$SRC_TREE" M="$PWD" ARCH=arm64 LLVM=1 LLVM_IAS=1 \
         CC=clang CROSS_COMPILE=aarch64-linux-gnu- \
         KBUILD_MODPOST_WARN=1 modules -j1

    # 无论上面成没成，只要当前目录有 ko，直接抓走
    if [ -f "hui_all.ko" ]; then
        cp hui_all.ko "$OUT_DIR/hui_${VER}.ko"
        echo "✅ 成功夺取: hui_${VER}.ko"
    else
        echo "❌ 彻底失败: $VER"
    fi
done
