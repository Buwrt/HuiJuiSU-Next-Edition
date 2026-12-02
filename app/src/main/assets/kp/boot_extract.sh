#!/system/bin/sh
#######################################################################################
# 定位当前槽位下用于修补的启动分区。
# 输出：BOOTIMAGE=<块设备路径> / BOOTIMAGE_KIND=boot|init_boot
#
# 标准 GKI（Android 13+）：kernel 在 boot 分区，init_boot 只含 ramdisk，
# 因此 boot 优先；只有找不到独立 boot 分区时才回退 init_boot。
#######################################################################################

IS_INSTALL_NEXT_SLOT="${1:-false}"

. ./util_functions.sh

if [ "$IS_INSTALL_NEXT_SLOT" = "true" ]; then
  # OTA 后目标槽位：从当前槽位取反（A/B 设备）
  SLOT=$(grep_cmdline androidboot.slot_suffix)
  [ -z "$SLOT" ] && SLOT=$(getprop ro.boot.slot_suffix)
  case "$SLOT" in
    *_a) SLOT='_b' ;;
    *_b) SLOT='_a' ;;
    *) abort "无法确定 OTA 目标槽位" ;;
  esac
  echo "SLOT=$SLOT"
else
  get_current_slot
fi

find_boot_image

[ -n "$BOOTIMAGE" ] || abort "未找到 boot 或 init_boot 分区"
[ -e "$BOOTIMAGE" ] || abort "分区路径不存在：$BOOTIMAGE"

echo "- 待修补分区：$BOOTIMAGE（${BOOTIMAGE_KIND:-boot}）"
true
