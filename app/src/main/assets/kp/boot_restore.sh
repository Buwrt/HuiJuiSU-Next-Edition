#!/system/bin/sh
#######################################################################################
# HuiJuiSU Next Edition · 原厂 boot 写回脚本
#
# 用途：一键独立化失败（写后校验不通过 / 自动回滚失败 / 重启验收失败）后，
#       把刷前备份的 stock-backup.img 写回 boot 分区，并把结果用机器可读
#       标记上报给 App，供 UI 明确告诉用户「能不能安全重启」。
#
# 用法：boot_restore.sh <stock-backup.img> <块设备路径>
# 工作目录需要：util_functions.sh（part_size / abort）
#######################################################################################
. ./util_functions.sh

BACKUP="$1"
DEV="$2"

[ -s "$BACKUP" ] || abort "备份文件不存在或为空：$BACKUP"
[ -b "$DEV" ] || [ -c "$DEV" ] || abort "恢复目标不是块设备：$DEV"

_sz=$(stat -c '%s' "$BACKUP" 2>/dev/null)
_psz=$(part_size "$DEV")
echo "RESTORE_IMG_SZ=${_sz:-0}"
echo "RESTORE_PART_SZ=${_psz:-0}"
[ -n "$_sz" ] && [ "$_sz" -gt 0 ] || abort "备份大小无法读取，已停止"
[ "$_psz" -gt 0 ] || abort "无法确定分区大小，已停止（拒绝盲目写入）"
[ "$_sz" -le "$_psz" ] || abort "备份 ${_sz} 字节大于分区 ${_psz} 字节，已停止"

hash_head() {
  local h
  h=$(dd if="$1" bs=4096 count=1 2>/dev/null | md5sum 2>/dev/null | cut -d' ' -f1)
  [ -n "$h" ] || h=$(dd if="$1" bs=4096 count=1 2>/dev/null | cksum 2>/dev/null | cut -d' ' -f1)
  echo "$h"
}

echo "- 写回原厂 boot：$DEV"
blockdev --setrw "$DEV" 2>/dev/null || true
if [ "$(blockdev --getro "$DEV" 2>/dev/null)" = "1" ]; then
  echo "RESTORE_FAILED=1"
  abort "分区仍为只读，无法恢复"
fi

_dd=$(dd if="$BACKUP" of="$DEV" bs=4096 iflag=fullblock conv=notrunc,fsync 2>&1)
_rc=$?
sync
blockdev --flushbufs "$DEV" 2>/dev/null || true
sleep 1
echo "RESTORE_DD_RC=$_rc"
[ -n "$_dd" ] && echo "RESTORE_DD_ERR=$(echo "$_dd" | tail -n 2 | tr '\n' ' ')"

_ref=$(hash_head "$BACKUP")
_dev=$(hash_head "$DEV")
echo "RESTORE_REF=$_ref"
echo "RESTORE_DEV=$_dev"

if [ "$_rc" -eq 0 ] && [ -n "$_ref" ] && [ "$_ref" = "$_dev" ]; then
  echo "RESTORE_OK=1"
  echo "- 原厂 boot 已恢复并通过摘要校验，可以正常重启"
else
  echo "RESTORE_FAILED=1"
  echo "- 恢复未通过校验：请勿重启，用上面的备份路径通过 fastboot / root shell 手动恢复"
  exit 1
fi
