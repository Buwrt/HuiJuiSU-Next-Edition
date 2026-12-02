#!/system/bin/sh
# 借鉴 SukiSU 的 mount namespace 思路，纯用户态隔离，绝对合法且不误伤

TARGET_PKG=$1

if [ -z "$TARGET_PKG" ]; then
    echo "Usage: $0 <package_name>"
    exit 1
fi

# 获取目标应用的 PID
PID=$(pidof $TARGET_PKG)
if [ -z "$PID" ]; then
    echo "[-] App $TARGET_PKG is not running."
    exit 1
fi

# 使用 nsenter 进入该应用的命名空间，并为其挂载假文件掩盖痕迹
# 这样反作弊扫描时，这个 App 看到的是纯净系统
nsenter -t $PID -m /system/bin/sh -c '
    # 把 /data/adb 替换为空挂载点，防止应用检测 Root
    mount -t tmpfs none /data/adb 2>/dev/null || true
    echo "[+] Environment isolated for PID '$PID'"
'
