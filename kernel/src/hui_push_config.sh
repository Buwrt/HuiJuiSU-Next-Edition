#!/system/bin/sh
# HUI 配置热更新脚本
# 用法: ./hui_push_config.sh com.miHoYo.Yuanshen 48000

if [ -z "$1" ]; then
    echo "Usage: $0 <game_package_name> [thermal_limit]"
    exit 1
fi

GAME_PKG=$1
THERMAL_LIMIT=${2:-48000} # 默认 48 度

echo "[*] 正在向内核推送动态配置..."

# 往 sysfs 里写入，内核立刻收到，不需要任何重启！
if [ -d "/sys/kernel/hui" ]; then
    echo "$GAME_PKG" > /sys/kernel/hui/game_pkg
    echo "$THERMAL_LIMIT" > /sys/kernel/hui/thermal_limit
    echo "[+] 推送成功！当前生效游戏: $(cat /sys/kernel/hui/game_pkg)"
    echo "[+] 当前温控阈值: $(cat /sys/kernel/hui/thermal_limit)"
else
    echo "[-] 找不到 /sys/kernel/hui，请确保 LKM 模块已加载"
fi
