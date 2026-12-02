#!/bin/bash
# HUI 终极暴力全量编译抓取脚本
# 不管报不报错，只要生成 .ko 就强行抓取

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

# 清空 output 目录，重新来过
rm -rf $OUT_DIR
mkdir -p $OUT_DIR

for kmi in "${KMIS[@]}"; do
    SRC_TREE="$HOME/gki-src/$kmi"
    
    # 找不到源码树就跳过
    if [ ! -d "$SRC_TREE" ]; then
        echo "⚠️ 找不到源码树: $SRC_TREE，跳过..."
        continue
    fi

    if [ "$kmi" = "common-android17-6.18" ]; then
        SRC_TREE="$SRC_TREE/common"
    fi

    VER=$(echo $kmi | grep -oE '[0-9]+\.[0-9]+$')
    echo "=========================================="
    echo "🔨 正在编译: $kmi (版本号: $VER)"
    echo "=========================================="
    
    # 清理，不管成功失败都继续
    make -C "$SRC_TREE" M="$PWD" clean > /dev/null 2>&1 || true
    
    # 编译，单线程，不管错报错不退出
    make -C "$SRC_TREE" M="$PWD" ARCH=arm64 LLVM=1 LLVM_IAS=1 \
         CC=clang CROSS_COMPILE=aarch64-linux-gnu- \
         KBUILD_MODPOST_WARN=1 modules -j1

    # 【最关键的一步】：只要当前目录有 hui_all.ko，立刻抓进 output
    if [ -f "hui_all.ko" ]; then
        cp hui_all.ko "$OUT_DIR/hui_${VER}.ko"
        echo "✅ 成功夺取: hui_${VER}.ko"
    else
        echo "❌ 彻底失败: $VER 没能生成 ko 文件"
    fi
done

echo "=========================================="
echo "🎉 编译抓取结束，当前 output 目录："
ls -lh $OUT_DIR/
echo "=========================================="
echo "👉 下一步请直接运行: ./build_release.sh"
