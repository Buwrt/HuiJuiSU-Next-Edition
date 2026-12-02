#!/bin/bash
# HUI 纯血管理器 - 终极语法与完整性扫描 v2

SRC_DIR=$(pwd)
SRC_TREE="$HOME/gki-src/common-android16-6.12"

echo "======================================================"
echo "🔍 开始执行发版前终极体检..."
echo "======================================================"

# 1. 提取 Makefile 中定义的模块名（完美处理多行续行符）
MODULES=$(sed ':a;N;$!ba;s/\\\n/ /g' Makefile | grep 'hui_all-y :=' | sed 's/hui_all-y :=//' | tr ' ' '\n' | sed 's/\.o//g' | grep -v '^$')

MISSING_COUNT=0
ERROR_COUNT=0
TOTAL_COUNT=0

for mod in $MODULES; do
    TOTAL_COUNT=$((TOTAL_COUNT + 1))
    FILE="${mod}.c"
    
    if [ ! -f "$FILE" ]; then
        echo "❌ 缺失文件: $FILE"
        MISSING_COUNT=$((MISSING_COUNT + 1))
    fi
done

if [ $MISSING_COUNT -gt 0 ]; then
    echo "======================================================"
    echo "🚨 体检中止！共发现 $MISSING_COUNT 个缺失文件。"
    exit 1
fi

echo "✅ 所有 $TOTAL_COUNT 个文件均已存在！准备进行单文件编译排错..."
echo "======================================================"

export PATH="/usr/lib/llvm-21/bin:$PATH"

for mod in $MODULES; do
    FILE="${mod}.c"
    echo -n "🔍 检查 $FILE ... "
    
    rm -f "${mod}.o"
    
    make -C "$SRC_TREE" M="$SRC_DIR" ARCH=arm64 LLVM=1 LLVM_IAS=1 \
         CC=clang CROSS_COMPILE=aarch64-linux-gnu- \
         KBUILD_MODPOST_WARN=1 "${mod}.o" > /tmp/hui_compile_err.log 2>&1

    if [ $? -eq 0 ]; then
        echo "✅ OK"
    else
        echo "❌ FAILED!"
        echo "------------------------------------------------------"
        # 只输出最后 15 行错误，防止刷屏
        tail -n 15 /tmp/hui_compile_err.log
        echo "------------------------------------------------------"
        ERROR_COUNT=$((ERROR_COUNT + 1))
    fi
done

echo "======================================================"
if [ $ERROR_COUNT -eq 0 ]; then
    echo "🎉 终极体检完毕！所有 $TOTAL_COUNT 个文件编译零报错！"
    echo "👉 直接跑 ./build_all_versions.sh 拿成品！"
else
    echo "🚨 体检完毕，共有 $ERROR_COUNT 个文件报错。"
    echo "👉 请把上面的报错发给老子！"
fi
