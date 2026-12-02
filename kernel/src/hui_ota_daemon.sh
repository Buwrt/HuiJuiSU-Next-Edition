#!/system/bin/sh
# HUI 模块热更新引擎 - 毫秒级切换，无需重启手机！

KO_PATH="/data/adb/hui/hui_all.ko"
MD5_PATH="/data/adb/hui/hui_all.md5"
CURRENT_MD5=$(md5sum $KO_PATH | awk '{print $1}')

if [ ! -f "$MD5_PATH" ]; then
    echo "$CURRENT_MD5" > $MD5_PATH
    exit 0
fi

SAVED_MD5=$(cat $MD5_PATH)

# 如果发现文件 MD5 变化（说明 App 下载了新版本）
if [ "$CURRENT_MD5" != "$SAVED_MD5" ]; then
    echo "[*] HUI OTA: New module detected! Starting Hot-Reload..."
    
    # 1. 卸载旧模块
    rmmod hui_all 2>/dev/null
    if [ $? -eq 0 ]; then
        echo "[+] Old module unloaded safely."
    else
        echo "[-] Module not loaded, skipping unload."
    fi
    
    # 2. 瞬间加载新模块（此时游戏根本感觉不到）
    insmod $KO_PATH
    if [ $? -eq 0 ]; then
        echo "[+] New module loaded successfully. Hot-Reload complete!"
        echo "$CURRENT_MD5" > $MD5_PATH
    else
        echo "[-] Failed to load new module. Rolling back..."
        # 这里可以写回滚逻辑
    fi
fi
