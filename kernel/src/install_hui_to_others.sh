#!/system/bin/sh
# HUI 纯血管理器 - 寄生安装与交接脚本 (兼容 KSU/Magisk)
# 原理：不修改 Boot.img，而是作为标准模块注入到现有的根生态中

MODDIR="/data/adb/modules/hui_parasite"
if [ -d "/data/adb/ksu" ]; then
    MODDIR="/data/adb/ksu/modules/hui_parasite"
fi

echo "[-] Creating module directory at $MODDIR"
mkdir -p $MODDIR
chmod 0755 $MODDIR

# 1. 创建模块标识文件 (module.prop)，让现有的管理器认领我们
cat << 'PROP' > $MODDIR/module.prop
id=hui_parasite
name=HUI Pure Kernel Manager
version=v1.0.0
versionCode=100
author=HuiJui
description=Powerful performance and stealth manager.
PROP

# 2. 核心交接逻辑：post-fs-data.sh (在 /data 挂载后、Zygote 启动前执行)
cat << 'POST' > $MODDIR/post-fs-data.sh
#!/system/bin/sh
# 严格等待 /data 挂载完成
while [ ! -d "/data/adb" ]; do sleep 0.1; done

# 设置环境变量，确保 insmod 能找到
export PATH=/sbin:/system/sbin:/system/bin:/system/xbin:$PATH

# 将 ko 文件和 daemon 拷贝到可执行目录
cp /data/adb/hui/hui_all.ko /dev/hui_all.ko
chmod 0644 /dev/hui_all.ko

# 【关键点 1】强制修复 SELinux 上下文，否则 insmod 直接失败
chcon u:object_r:system_file:s0 /dev/hui_all.ko

# 【关键点 2】同步加载模块
insmod /dev/hui_all.ko
if [ $? -eq 0 ]; then
    echo "HUI: Kernel Module loaded perfectly."
else
    echo "HUI: Kernel Module load FAILED!"
fi
POST

chmod 0755 $MODDIR/post-fs-data.sh

# 3. 服务拉起 (在系统启动完成后执行，确保前台 UI 稳定)
cat << 'SERV' > $MODDIR/service.sh
#!/system/bin/sh
# 等待系统 UI 启动
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done

# 给 Daemon 打上权限并拉起
chmod 0755 /data/adb/hui/hui_daemon
chcon u:object_r:system_file:s0 /data/adb/hui/hui_daemon
/data/adb/hui/hui_daemon &
SERV

chmod 0755 $MODDIR/service.sh

# 4. 创建防卸载保护
touch $MODDIR/disable
rm -f $MODDIR/disable # 确保没有被禁用

echo "[-] HUI Parasite Installation Complete. Please REBOOT."
