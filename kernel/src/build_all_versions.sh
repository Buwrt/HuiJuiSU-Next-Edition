#!/bin/bash

KMIS=(
    "common-android12-5.10"
    "common-android13-5.10"
    "common-android13-5.15"
    "common-android14-5.15"
    "common-android14-6.1"
    "common-android15-6.6"
    "common-android16-6.12"
    "common-android17-6.18"
)

export PATH="/usr/lib/llvm-21/bin:$PATH"
OUT_DIR="$(pwd)/output"
mkdir -p $OUT_DIR

# 先把刚才手动编出来的 5.10 塞进去
if [ -f "hui_all.ko" ]; then
    cp hui_all.ko "$OUT_DIR/hui_5.10.ko"
    echo "✅ 预存成功: hui_5.10.ko"
fi

for kmi in "${KMIS[@]}"; do
    SRC_TREE="$HOME/gki-src/$kmi"
    if [ ! -d "$SRC_TREE" ]; then continue; fi

    if [ "$kmi" = "common-android17-6.18" ]; then
        SRC_TREE="$SRC_TREE/common"
    fi

    VER=$(echo $kmi | grep -oE '[0-9]+\.[0-9]+$')
    
    # 如果已经存在了，跳过
    if [ -f "$OUT_DIR/hui_${VER}.ko" ]; then
        echo "⏩ 已存在: hui_${VER}.ko，跳过"
        continue
    fi

    echo "=========================================="
    echo "🔨 正在编译: $kmi (版本号: $VER)"
    echo "=========================================="
    
    make -C "$SRC_TREE" M="$PWD" clean > /dev/null 2>&1 || true
    
    # 关键修改：强制使用 -j1 单线程，防止老内核并发崩溃
    make -C "$SRC_TREE" M="$PWD" ARCH=arm64 LLVM=1 LLVM_IAS=1 \
         CC=clang CROSS_COMPILE=aarch64-linux-gnu- \
         KBUILD_MODPOST_WARN=1 modules -j1 || { echo "❌ 失败: $VER"; continue; }

    if [ -f "hui_all.ko" ]; then
        cp hui_all.ko "$OUT_DIR/hui_${VER}.ko"
        echo "✅ 成功: hui_${VER}.ko"
    else
        echo "❌ 失败: 找不到 .ko"
    fi
done
