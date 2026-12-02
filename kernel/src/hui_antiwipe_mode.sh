#!/system/bin/sh
# HUI 防格机联动脚本

MODE_FILE="/data/adb/hui/antiwipe_enabled"

if [ "$1" = "enable" ]; then
    touch $MODE_FILE
    echo "[+] HUI Anti-Wipe Shield ENABLED."
    # 在 UI 上提示：已开启底层防格机，恶意指令将被内核直接拦截！
elif [ "$1" = "disable" ]; then
    rm -f $MODE_FILE
    echo "[-] HUI Anti-Wipe Shield DISABLED."
else
    if [ -f "$MODE_FILE" ]; then
        echo "Status: ENABLED"
    else
        echo "Status: DISABLED"
    fi
fi
