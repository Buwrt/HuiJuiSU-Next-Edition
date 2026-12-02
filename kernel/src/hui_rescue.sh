#!/system/bin/sh
# HUI 终极自愈脚本，放在 service.sh 里后台常驻

MODDIR=${0%/*}
KO_PATH="$MODDIR/hui_all.ko"

while true; do
    # 每 15 秒检查一次心跳
    sleep 15
    
    # 检查内核心跳是否存在
    if [ ! -f "/proc/hui_heartbeat" ]; then
        echo "[$(date)] HUI Rescue: Kernel module was killed or failed to load! Re-loading..." >> /data/local/tmp/hui_rescue.log
        
        # 再次强制应用权限
        chcon u:object_r:system_file:s0 "$KO_PATH" 2>/dev/null
        
        # 静默尝试重新加载
        insmod "$KO_PATH" 2>/dev/null
        
        if [ $? -eq 0 ]; then
            echo "[$(date)] HUI Rescue: Module successfully revived!" >> /data/local/tmp/hui_rescue.log
        fi
    fi

    # 检查 Daemon 进程是否存在
    if ! pgrep -f "hui_daemon" > /dev/null; then
        echo "[$(date)] HUI Rescue: Daemon died! Restarting..." >> /data/local/tmp/hui_rescue.log
        chmod +x "$MODDIR/hui_daemon"
        chcon u:object_r:system_file:s0 "$MODDIR/hui_daemon"
        "$MODDIR/hui_daemon" &
    fi
done
