#!/system/bin/sh
#######################################################################################
# HuiJuiSU Next Edition · KernelPatch 启动镜像工具函数
#
# 移植并精简自 bmax121/APatch 的 app/src/main/assets/util_functions.sh
# （原始工具函数 credits: topjohnwu）。只保留「定位 boot/init_boot 分区、
# 校验、刷写」相关能力，Magisk 安装与 recovery 迁移逻辑不再带入，
# 以明确本项目血统为 APatch / KernelPatch，而非 Magisk 或 KernelSU 下游。
#######################################################################################

BOOTMODE=true
OUTFD=1

# ---------- kptools 可执行文件定位 ----------
# Android 10+ 对 targetSdk>=29 的应用有 W^X 限制：从 assets 释放到
# /data/user/0/<pkg>/files 的 ELF 即使 chmod +x，普通 app 域 execve 仍会被
# SELinux 拒绝，报 "Permission denied"。root shell 域不受此限，这正是
# 「修补并安装」能解包、而「选择要修补的镜像」在解包第一步就 EACCES 的原因。
#
# 解决：构建时把同一份 kptools 作为 jniLibs/arm64-v8a/libkptools.so 打包，
# 系统解压到 nativeLibraryDir（不可写但允许执行）。Kotlin 侧把该绝对路径
# 写入 kptools.path，这里读取；KPTOOLS 环境变量可显式覆盖；最后兜底 ./kptools。
if [ -z "${KPTOOLS:-}" ] && [ -f kptools.path ]; then
  _kp_candidate=$(cat kptools.path 2>/dev/null)
  # 只要文件存在就采用，不要因为 -x 判断失败就悄悄退回 ./kptools：
  # 退回 filesDir 副本必然 EACCES，反而把真正的错误藏起来。
  [ -n "$_kp_candidate" ] && [ -f "$_kp_candidate" ] && KPTOOLS="$_kp_candidate"
  unset _kp_candidate
fi
[ -n "${KPTOOLS:-}" ] || KPTOOLS=./kptools
export KPTOOLS

ui_print() { echo "$1"; }
abort() { >&2 echo "- $1"; exit 1; }

toupper() { echo "$@" | tr '[:lower:]' '[:upper:]'; }

grep_cmdline() {
  local REGEX="s/^$1=//p"
  { echo $(cat /proc/cmdline)$(sed -e 's/[^"]//g' -e 's/""//g' /proc/cmdline) | xargs -n 1; \
    sed -e 's/ = /=/g' -e 's/, /,/g' -e 's/"//g' /proc/bootconfig; \
  } 2>/dev/null | sed -n "$REGEX"
}

grep_prop() {
  local REGEX="s/^$1=//p"
  shift
  local FILES=$@
  [ -z "$FILES" ] && FILES='/system/build.prop'
  cat $FILES 2>/dev/null | tr -d '\r' | sed -n "$REGEX" | head -n 1
}

find_block() {
  local BLOCK DEV DEVICE DEVNAME PARTNAME UEVENT
  for BLOCK in "$@"; do
    DEVICE=$(find /dev/block \( -type b -o -type c -o -type l \) -iname "$BLOCK" 2>/dev/null | head -n 1)
    if [ -n "$DEVICE" ]; then
      readlink -f "$DEVICE"
      return 0
    fi
  done
  for UEVENT in /sys/dev/block/*/uevent; do
    [ -f "$UEVENT" ] || continue
    DEVNAME=$(grep_prop DEVNAME "$UEVENT")
    PARTNAME=$(grep_prop PARTNAME "$UEVENT")
    for BLOCK in "$@"; do
      if [ "$(toupper "$BLOCK")" = "$(toupper "$PARTNAME")" ]; then
        echo "/dev/block/$DEVNAME"
        return 0
      fi
    done
  done
  for DEV in "$@"; do
    DEVICE=$(find /dev \( -type b -o -type c -o -type l \) -maxdepth 1 -iname "$DEV" 2>/dev/null | head -n 1)
    if [ -n "$DEVICE" ]; then
      readlink -f "$DEVICE"
      return 0
    fi
  done
  return 1
}

# 结果写入 SLOT
get_current_slot() {
  SLOT=$(grep_cmdline androidboot.slot_suffix)
  if [ -z "$SLOT" ]; then
    SLOT=$(grep_cmdline androidboot.slot)
    [ -z "$SLOT" ] || SLOT="_${SLOT}"
  fi
  if [ -z "$SLOT" ]; then SLOT=$(getprop ro.boot.slot_suffix); fi
  [ "$SLOT" = "normal" ] && unset SLOT
  [ -z "$SLOT" ] || echo "SLOT=$SLOT"
}

# 结果写入 BOOTIMAGE / BOOTIMAGE_KIND
# 优先定位含 kernel 的 boot；仅当设备确实没有独立 boot 分区时才回退 init_boot。
# 注意：标准 GKI 设备（Android 13+）的 kernel 仍在 boot 分区，init_boot 只放 ramdisk，
# 不应把 init_boot 当默认修补对象。boot_patch.sh 会再做一次「镜像内是否含 kernel」校验。
find_boot_image() {
  BOOTIMAGE=""
  BOOTIMAGE_KIND="boot"
  if [ -n "$SLOT" ]; then
    BOOTIMAGE=$(find_block "boot$SLOT")
  fi
  if [ -z "$BOOTIMAGE" ]; then
    BOOTIMAGE=$(find_block kern-a android_boot kernel bootimg boot lnx boot_a)
  fi
  if [ -z "$BOOTIMAGE" ]; then
    BOOTIMAGE=$(grep -v '#' /etc/*fstab* 2>/dev/null | grep -E '/boot(img)?[^a-zA-Z]' | \
      grep -oE '/dev/[a-zA-Z0-9_./-]*' | head -n 1)
  fi
  if [ -z "$BOOTIMAGE" ]; then
    BOOTIMAGE=$(find_block "init_boot$SLOT" init_boot)
    [ -z "$BOOTIMAGE" ] || BOOTIMAGE_KIND="init_boot"
  fi
  [ -z "$BOOTIMAGE" ] || {
    echo "BOOTIMAGE=$BOOTIMAGE"
    echo "BOOTIMAGE_KIND=$BOOTIMAGE_KIND"
  }
}

# 取块设备字节数。部分 ROM 的 toybox 没有 blockdev --getsize64，
# 或 --getsize64 返回空 —— 旧版这时会静默跳过「产物是否放得进分区」检查，
# 于是 dd 写到分区末尾失败却没人知道。这里三路兜底，拿不到就返回 0
# 让调用方明确报「无法确定分区大小」，绝不假装检查过。
part_size() {
  local d="$1" n sz maj min blocks name rest
  sz=$(blockdev --getsize64 "$d" 2>/dev/null)
  n=${d##*/}
  if [ -z "$sz" ] || [ "$sz" = "0" ]; then
    if [ -r "/sys/class/block/$n/size" ]; then
      sz=$(cat "/sys/class/block/$n/size" 2>/dev/null)
      [ -n "$sz" ] && sz=$((sz * 512))
    fi
  fi
  if [ -z "$sz" ] || [ "$sz" = "0" ]; then
    if [ -r /proc/partitions ]; then
      while read -r maj min blocks name rest; do
        if [ "$name" = "$n" ]; then sz=$((blocks * 1024)); break; fi
      done < /proc/partitions
    fi
  fi
  echo "${sz:-0}"
}

# 写镜像到块设备。
# 返回码：0 成功 / 2 分区只读 / 3 产物放不进分区 / 4 dd 写入失败 / 5 导出失败
# 旧实现有 3 个致命问题，本轮全部修掉：
#   1. `eval "$CMD1" | dd ...` 管道的退出码只取 dd，cat 解压失败被吞；
#   2. dd 的 stderr 直接 2>/dev/null，写保护 / ENOSPC / 短写全看不见；
#   3. 函数末尾无条件 `return 0`，dd 返回非 0 也照样报成功 —— 这正是
#      「刷回成功 → 写后校验失败」却从来不报「刷写失败」的原因。
flash_image() {
  local src dd_err rc img_sz blk_sz blk_bs
  case "$1" in
    *.gz)
      src="$1.raw"
      gzip -d < "$1" > "$src" 2>/dev/null || { echo "FLASH_FAIL=解压产物失败"; return 4; }
      ;;
    *) src="$1" ;;
  esac
  if [ -b "$2" ] || [ -c "$2" ]; then
    img_sz=$(stat -c '%s' "$src" 2>/dev/null)
    blk_sz=$(part_size "$2")
    blk_bs=$(blockdev --getbsz "$2" 2>/dev/null)
    if [ -z "$blk_bs" ] || [ "$blk_bs" = "0" ]; then blk_bs=4096; fi
    if [ -z "$img_sz" ] || [ "$img_sz" -le 0 ]; then
      echo "FLASH_FAIL=无法读取产物大小"; return 3
    fi
    if [ "$blk_sz" -le 0 ]; then
      echo "FLASH_FAIL=无法确定分区大小（blockdev/sysfs/partitions 均未取到）"; return 3
    fi
    if [ "$img_sz" -gt "$blk_sz" ]; then
      echo "FLASH_FAIL=产物 ${img_sz} 字节大于分区 ${blk_sz} 字节，禁止截断刷入"
      return 3
    fi
    # 先尝试解除只读；setrw 在某些 toybox 上不存在，所以还要看 getro
    blockdev --setrw "$2" 2>/dev/null || true
    if [ "$(blockdev --getro "$2" 2>/dev/null)" = "1" ]; then
      echo "FLASH_FAIL=分区仍为只读，拒绝刷写"; return 2
    fi
    # 不用管道：dd 的 stderr 与退出码都必须如实上报
    dd_err=$(dd if="$src" of="$2" bs="$blk_bs" iflag=fullblock \
      conv=notrunc,fsync 2>&1)
    rc=$?
    sync
    blockdev --flushbufs "$2" 2>/dev/null || true
    echo "FLASH_DD_RC=$rc"
    echo "FLASH_DD_BYTES=${img_sz}"
    echo "FLASH_DD_PART=${blk_sz}"
    [ -n "$dd_err" ] && \
      echo "FLASH_DD_ERR=$(echo "$dd_err" | tail -n 2 | tr '\n' ' ')"
    if [ "$rc" -ne 0 ]; then
      echo "FLASH_FAIL=dd 写入失败（rc=$rc）"; return 4
    fi
  else
    echo "- 目标不是块设备，按文件导出：$2"
    cat "$src" > "$2" 2>/dev/null || { echo "FLASH_FAIL=导出失败"; return 5; }
  fi
  return 0
}
