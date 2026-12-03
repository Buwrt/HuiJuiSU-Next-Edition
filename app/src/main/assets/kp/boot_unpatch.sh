#!/system/bin/sh
#######################################################################################
# 撤销 KernelPatch 内核补丁 / 恢复原厂启动镜像
# 用法：boot_unpatch.sh <bootimage|块设备> [true|false]
#######################################################################################

. ./util_functions.sh

BOOTIMAGE="$1"
FLASH_TO_DEVICE="${2:-false}"

[ -e "$BOOTIMAGE" ] || abort "目标镜像不存在：$BOOTIMAGE"
[ -x "$KPTOOLS" ] || abort "kptools 未释放或不可执行"

# 有原厂备份时优先整镜像恢复，最安全
if [ -s ori.img ]; then
  echo "- 发现原厂备份 ori.img，直接作为恢复镜像"
  cp ori.img new-boot.img || abort "复制备份失败"
else
  if [ ! -f kernel ]; then
    echo "- 解包启动镜像"
    "$KPTOOLS" unpack "$BOOTIMAGE" || abort "解包失败"
  fi
  if "$KPTOOLS" -i kernel -l 2>/dev/null | grep -q 'patched=false'; then
    echo "- 内核未打补丁，无需撤销"
    exit 0
  fi
  mv kernel kernel.ori
  echo "- 撤销内核补丁"
  "$KPTOOLS" -u --image kernel.ori --out kernel || abort "撤销补丁失败"
  echo "- 重新打包"
  "$KPTOOLS" repack "$BOOTIMAGE" || abort "重打包失败"
fi

[ -s new-boot.img ] || abort "恢复镜像未生成"
if [ "$FLASH_TO_DEVICE" = "true" ]; then
  flash_image new-boot.img "$BOOTIMAGE" || abort "刷写失败"
  echo "- 已刷回原厂内核镜像"
else
  echo "- 恢复镜像：new-boot.img，请用 fastboot 刷入"
fi
true
