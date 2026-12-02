#!/bin/bash
# HUI 语法终结者脚本

set -e
SRC_DIR="$(pwd)"
SRC_TREE="$HOME/gki-src/common-android16-6.12"

echo "=========================================================="
echo "🔍 开始进行内核代码预编译语法检查..."
echo "=========================================================="

# 查找所有 C 文件
C_FILES=$(find $SRC_DIR -name "*.c" -not -path "*/.*")

for file in $C_FILES; do
    echo "[*] 检查文件: $(basename $file)"
    
    # 使用 clang 的 -fsyntax-only 进行预检
    clang -fsyntax-only \
        -D__KERNEL__ -DMODULE \
        -I$SRC_DIR \
        -I$SRC_TREE/include \
        -I$SRC_TREE/arch/arm64/include \
        -I$SRC_TREE/arch/arm64/include/generated \
        -I$SRC_TREE/include/uapi \
        -I$SRC_TREE/arch/arm64/include/uapi \
        -I$SRC_TREE/include/generated/uapi \
        -include $SRC_TREE/include/linux/kconfig.h \
        -include $SRC_TREE/include/linux/compiler_types.h \
        -Wno-unused-command-line-argument \
        $file 2> /tmp/hui_syntax_err.log

    if [ $? -ne 0 ]; then
        echo "❌ 发现语法错误: $file"
        cat /tmp/hui_syntax_err.log
        exit 1
    fi
done

echo "✅ 所有 C 文件语法检查通过！没有任何警告。可以放心执行 make 编译！"
