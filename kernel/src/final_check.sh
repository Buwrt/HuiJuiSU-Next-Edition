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
mkdir -p output

for kmi in "${KMIS[@]}"; do
    SRC_TREE="$HOME/gki-src/$kmi"
    [ ! -d "$SRC_TREE" ] && continue
    if [ "$kmi" = "common-android17-6.18" ]; then
        SRC_TREE="$SRC_TREE/common"
    fi

    VER=$(echo $kmi | grep -oE '[0-9]+\.[0-9]+$')
    echo "=========================================="
    echo "🔨 正在编译: $kmi (版本: $VER)"
    echo "=========================================="
    
    make -C "$SRC_TREE" M="$PWD" clean > /dev/null 2>&1 || true
    
    # 跑编译，把日志存下来
    if make -C "$SRC_TREE" M="$PWD" ARCH=arm64 LLVM=1 LLVM_IAS=1 \
         CC=clang CROSS_COMPILE=aarch64-linux-gnu- \
         KBUILD_MODPOST_WARN=1 modules -j1 > /tmp/hui_build_${VER}.log 2>&1; then
        if [ -f "hui_all.ko" ]; then
            cp hui_all.ko "output/hui_${VER}.ko"
            echo "✅ 成功: hui_${VER}.ko"
        else
            echo "❌ 异常: 编译无报错，但找不到 hui_all.ko"
        fi
    else
        echo "❌ 失败: 编译报错！请把 /tmp/hui_build_${VER}.log 的内容发给我！"
        tail -n 15 /tmp/hui_build_${VER}.log
        # 不退出，继续下一个，把所有错的都揪出来
    fi
done
