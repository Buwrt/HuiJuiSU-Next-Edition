#!/bin/bash
# HUI 终极混淆与压缩脚本

KO_FILE="hui_all.ko"

if [ ! -f "$KO_FILE" ]; then
    echo "[-] Cannot find $KO_FILE"
    exit 1
fi

echo "[*] Stripping debug symbols..."
llvm-strip --strip-debug "$KO_FILE"

echo "[*] Stripping all symbols (except needed ones)..."
# 注意：不要全部 strip 完，因为内核加载需要 __this_module 等符号。
# 这步可以压缩体积并去掉冗余信息
llvm-objcopy --remove-section=.comment --remove-section=.note.gnu.build-id "$KO_FILE"

echo "[+] Done. Resulting size:"
ls -lh "$KO_FILE"
