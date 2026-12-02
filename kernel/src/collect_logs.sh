#!/system/bin/sh
# HUI 崩溃日志一键抓取脚本

OUT_DIR="/sdcard/HUI_Logs"
mkdir -p $OUT_DIR

echo "[*] 正在抓取内核日志..."
dmesg | grep -iE "hui|panic|oops|bug|fail" > $OUT_DIR/dmesg_hui.log

echo "[*] 正在抓取系统属性..."
getprop > $OUT_DIR/getprop.log

echo "[*] 正在抓取模块心跳状态..."
if [ -f "/proc/hui_heartbeat" ]; then
    cat /proc/hui_heartbeat > $OUT_DIR/heartbeat.log
else
    echo "KERNEL_DEAD" > $OUT_DIR/heartbeat.log
fi

echo "[*] 正在抓取守护进程日志..."
if [ -f "/data/local/tmp/hui_boot.log" ]; then
    cp /data/local/tmp/hui_boot.log $OUT_DIR/
fi

echo "[*] 正在抓取当前系统负载..."
top -n 1 > $OUT_DIR/top.log

echo "[*] 打包日志..."
cd /sdcard
tar -czvf HUI_Debug_Logs.tar.gz HUI_Logs/
rm -rf HUI_Logs

echo "[+] 抓取完成！请把 /sdcard/HUI_Debug_Logs.tar.gz 发给开发者。"
