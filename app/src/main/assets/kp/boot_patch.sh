#!/system/bin/sh
#######################################################################################
# HuiJuiSU Next Edition · KernelPatch 内核镜像修补脚本
#
# 上游：bmax121/APatch 的 app/src/main/assets/boot_patch.sh
# 目标：把 kpimg 注入原厂 boot（或少数设备的 init_boot）里的 Linux kernel，
#       用户只需刷回这一份镜像，重启后即获得内核级 Root，并可加载 KPM。
#
# 用法：boot_patch.sh <SuperKey> <bootimage|块设备> [true|false] [kptools 额外参数]
#   true  = 直接刷回目标分区（需要已获得 Root 的 shell）
#   false = 只产出 new-boot.img，由用户用 fastboot 刷入（首次安装走这条）
#
# 工作目录需要：kptools（可执行）、kpimg、util_functions.sh、本脚本
#
# 与上游的关键差异（安全修复）：
#   · SuperKey 强制非空、长度 8..63、拒绝 "su"/"superkey"/"12345678" 等弱口令；
#   · 永远显式传 -S "$SUPERKEY" 写入内核，绝不省略该参数；
#     上游在 key == "su" 时会省略 -S，等价于把固定指纹写进每一份镜像，
#     这正是 FolkPatch 4.3~V5.0-KP-0.13.8 硬编码默认 SuperKey 提权漏洞的成因。
#   · 不修改 ramdisk、不注入 init 包装、不依赖 LKM，避免 KernelSU 式特征。
#######################################################################################

. ./util_functions.sh

echo "****************************"
echo " HuiJuiSU · KernelPatch 内核修补"
echo "****************************"

SUPERKEY="$1"
BOOTIMAGE="$2"
FLASH_TO_DEVICE="${3:-false}"
[ "$FLASH_TO_DEVICE" = "true" ] && shift 3 || { FLASH_TO_DEVICE=false; shift 2; }

# ---------- SuperKey 强校验 ----------
[ -n "$SUPERKEY" ] || abort "SuperKey 不能为空"
[ "${#SUPERKEY}" -ge 8 ] || abort "SuperKey 至少 8 位"
[ "${#SUPERKEY}" -lt 64 ] || abort "SuperKey 不能超过 63 位"
case "$SUPERKEY" in
  su|superkey|12345678|password|huijuisu|apatch)
    abort "拒绝使用默认/弱 SuperKey，请设置只有你知道的密钥" ;;
esac
case "$SUPERKEY" in
  *[!A-Za-z0-9_.-]*)
    abort "SuperKey 仅允许字母、数字、下划线、点、连字符" ;;
esac

[ -e "$BOOTIMAGE" ] || abort "目标镜像不存在：$BOOTIMAGE"
[ -x "$KPTOOLS" ] || abort "kptools 不可执行：$KPTOOLS。请确认已安装含 lib/arm64-v8a/libkptools.so 的新版 APK；Android 10+ 不允许执行 /data/user/0/.../files 下的 ELF（W^X）"
[ -f ./kpimg ] || abort "kpimg 内核补丁镜像缺失（请先运行 fetch_kernelpatch.py）"

# ---------- 解包 ----------
if [ ! -f kernel ]; then
  echo "- 解包启动镜像"
  "$KPTOOLS" unpack "$BOOTIMAGE" "$@" || abort "解包失败"
fi

# ---------- 内核存在性 / 分区口径校验 ----------
[ -s kernel ] || {
  [ "${BOOTIMAGE_KIND:-boot}" = "init_boot" ] && \
    abort "该 init_boot 镜像不含 kernel，标准 GKI 设备请改刷 boot 分区，禁止刷入修补产物"
  abort "镜像内未找到 kernel，已停止修补"
}

# ---------- 内核信息 / KALLSYMS 校验 ----------
# 严禁把 kptools 输出塞进 shell 变量再用 printf 传给外部命令：
# 部分设备 `-f` 会 dump 完整符号表（数 MB），而 Linux 对单个 argv 参数有
# MAX_ARG_STRLEN（通常 128 KiB）硬限制，/system/bin/printf 会直接报
# "Argument list too long"；grep 拿到空输入后又误报"未开启 KALLSYMS"。
# 这里落盘再 grep，全程走文件，不经过 argv，同时保留 rc 与输出便于诊断。
INFO_FILE=kallsyms.info
if ! "$KPTOOLS" -i kernel -f > "$INFO_FILE" 2>&1; then
  echo "- 内核信息读取失败，末尾输出："
  tail -n 5 "$INFO_FILE" >&2
  abort "kptools 无法解析 kernel，已停止修补"
fi
[ -s "$INFO_FILE" ] || abort "内核信息为空，无法判定 KALLSYMS 状态"
echo "- 内核信息已读取：$(wc -c < "$INFO_FILE") 字节"
grep -q 'CONFIG_KALLSYMS=y' "$INFO_FILE" || {
  echo "- 内核信息摘要（前 6 行）："
  head -n 6 "$INFO_FILE" >&2
  abort "未在内核信息中检出 CONFIG_KALLSYMS=y，无法定位符号，已停止修补"
}

if "$KPTOOLS" -i kernel -l 2>/dev/null | grep -q 'patched=false'; then
  echo "- 备份原厂镜像为 ori.img"
  cp "$BOOTIMAGE" ori.img 2>/dev/null || true
fi

mv kernel kernel.ori

# ---------- 注入 kpimg（显式写入用户 SuperKey） ----------
echo "- 注入 KernelPatch 核心镜像（kpimg）"
"$KPTOOLS" -p -i kernel.ori -S "$SUPERKEY" -k kpimg -o kernel "$@" || \
  abort "内核注入失败，已保留 kernel.ori，请勿刷入"

echo "- 重新打包启动镜像"
"$KPTOOLS" repack "$BOOTIMAGE" || abort "重打包失败"

# kptools 是 native ELF，重打包产物可能以不含读位的 mode 创建
# （进程靠已打开的 fd 写完即退出，并不需要文件本身可读）。
# App 侧 stat 能看到长度，但 File.copyTo / cat 打开源文件读取时会
# 报 "open failed: EACCES (Permission denied)"。这里显式补读位，
# 同时让脚本内 flash_image 的 cat 也能读到产物。
chmod 0644 new-boot.img 2>/dev/null || true

# 复用上面已落盘的内核信息，避免对 51MB 的 kernel.ori 再跑一次 -f。
if ! grep -q 'CONFIG_KALLSYMS_ALL=y' "$INFO_FILE"; then
  echo "- 警告：内核未开启 CONFIG_KALLSYMS_ALL，可能无法正常启动"
  echo "- 请务必保留原厂 boot/init_boot 备份以便恢复"
fi

[ -f new-boot.img ] && [ -s new-boot.img ] || abort "new-boot.img 未生成，拒绝后续操作"
# app 进程随后要读这份产物导出到下载目录。部分 ROM 下 kptools repack
# 产出的文件模式不带读位，普通应用 FileInputStream 会报 EACCES，
# 这里显式放开，避免"修补成功但导出失败"。
chmod 644 new-boot.img 2>/dev/null || true

# 取文件 / 块设备第 N 个 4096 字节块的摘要。
# 只比头部不足以发现「只写进了一半」：刷写校验同时比头部与产物覆盖范围的末块。
# md5sum 为主，老 toybox 无 md5sum 时回退 cksum。
hash_at() {
  local h
  h=$(dd if="$1" bs=4096 skip="$2" count=1 2>/dev/null | md5sum 2>/dev/null | cut -d' ' -f1)
  [ -n "$h" ] || h=$(dd if="$1" bs=4096 skip="$2" count=1 2>/dev/null | cksum 2>/dev/null | cut -d' ' -f1)
  echo "$h"
}

# ---------- 刷写或导出 ----------
if [ "$FLASH_TO_DEVICE" = "true" ]; then
  [ -b "$BOOTIMAGE" ] || [ -c "$BOOTIMAGE" ] || abort "直接刷写需要块设备路径"

  # 一键独立化必须先留原厂镜像：万一 AVB 回滚 / 刷错分区 / 新内核起不来，
  # 用户还能用「恢复」页写回。备份失败就绝不刷写。
  echo "- 刷前备份原厂镜像"
  dd if="$BOOTIMAGE" of=stock-backup.img bs=4096 2>/dev/null || abort "备份原厂镜像失败，已停止刷写"
  [ -s stock-backup.img ] || abort "原厂备份为空，已停止刷写"
  chmod 644 stock-backup.img 2>/dev/null || true
  echo "STOCK_BACKUP=$PWD/stock-backup.img"

  # ---------- 刷前容量预检 ----------
  # 日志里 vbmeta_offset 后移（shift=-712704）就是 kptools 重打包把镜像放大了。
  # 产物一旦超过 boot 分区，dd 会写超界；旧版取不到分区大小就跳过检查，
  # 错误还被 flash_image 吞掉，最后只表现为「写后校验失败」。这里必须先挡住。
  _img_sz=$(stat -c '%s' new-boot.img 2>/dev/null)
  _part_sz=$(part_size "$BOOTIMAGE")
  echo "IMG_SZ=${_img_sz:-0}"
  echo "PART_SZ=${_part_sz:-0}"
  echo "BACKUP_SZ=$(stat -c '%s' stock-backup.img 2>/dev/null)"
  [ -n "$_img_sz" ] && [ "$_img_sz" -gt 0 ] || \
    abort "产物大小无法读取，已停止刷写（原厂分区未被写入）"
  [ "$_part_sz" -gt 0 ] || \
    abort "无法确定 boot 分区大小，已停止刷写（原厂分区未被写入；请改用导出 + fastboot）"
  [ "$_img_sz" -le "$_part_sz" ] || \
    abort "修补产物 ${_img_sz} 字节大于 boot 分区 ${_part_sz} 字节（kptools 重打包放大了镜像、AVB footer 被后移），已拒绝刷写；原厂分区未被写入。请导出后用 fastboot 刷入，或先确认分区容量。"

  # ---------- 校验失败时自动回滚 ----------
  # 旧版只丢一句「请勿重启，立即用 stock-backup.img 恢复原厂 boot」，
  # 但此时分区可能已被写了一半，让用户手动 dd 既不现实也不安全。
  # 现在立刻写回刚备份的原厂镜像并再次校验，用 ROLLBACK_OK / ROLLBACK_FAILED 明确上报。
  rollback_and_exit() {
    echo "- 写后校验未通过，开始自动恢复原厂 boot"
    echo "FAIL_REASON=$1"
    sync
    blockdev --flushbufs "$BOOTIMAGE" 2>/dev/null || true
    if flash_image stock-backup.img "$BOOTIMAGE"; then
      sync
      blockdev --flushbufs "$BOOTIMAGE" 2>/dev/null || true
      _bak=$(hash_at stock-backup.img 0)
      _now=$(hash_at "$BOOTIMAGE" 0)
      echo "ROLLBACK_HEAD_REF=$_bak"
      echo "ROLLBACK_HEAD_DEV=$_now"
      if [ -n "$_bak" ] && [ "$_bak" = "$_now" ]; then
        echo "ROLLBACK_OK=1"
        echo "- 已恢复原厂 boot 并通过校验，可以正常重启"
      else
        echo "ROLLBACK_FAILED=1"
        echo "- 自动恢复校验失败：请勿重启！用 STOCK_BACKUP 手动恢复"
      fi
    else
      echo "ROLLBACK_FAILED=1"
      echo "- 自动恢复写入失败：请勿重启！用 STOCK_BACKUP 手动恢复"
    fi
    echo "WRITE_VERIFIED=0"
    exit 1
  }

  echo "- 刷回 $BOOTIMAGE"
  if ! flash_image new-boot.img "$BOOTIMAGE"; then
    rollback_and_exit "dd 刷写未成功（详见 FLASH_DD_RC / FLASH_FAIL）"
  fi
  sync
  blockdev --flushbufs "$BOOTIMAGE" 2>/dev/null || true
  # 部分内核刷完立刻读会命中旧缓存；丢弃块设备缓存后短等再读
  sleep 1

  echo "- 写后校验分区内容（头部 + 产物末块）"
  _tail_blk=$((_img_sz / 4096 - 1))
  [ "$_tail_blk" -lt 0 ] && _tail_blk=0
  _ref=$(hash_at new-boot.img 0)
  _dev=$(hash_at "$BOOTIMAGE" 0)
  echo "HEAD_REF=$_ref"
  echo "HEAD_DEV=$_dev"
  _ok=1
  [ -n "$_ref" ] && [ "$_ref" = "$_dev" ] || _ok=0
  if [ "$_ok" = "1" ] && [ "$_tail_blk" -gt 0 ]; then
    _tref=$(hash_at new-boot.img "$_tail_blk")
    _tdev=$(hash_at "$BOOTIMAGE" "$_tail_blk")
    echo "TAIL_REF=$_tref"
    echo "TAIL_DEV=$_tdev"
    [ -n "$_tref" ] && [ "$_tref" = "$_tdev" ] || _ok=0
  fi
  if [ "$_ok" != "1" ]; then
    rollback_and_exit "分区内容与修补产物不一致（HEAD_REF/HEAD_DEV 或 TAIL_REF/TAIL_DEV 不同）"
  fi
  echo "- 写后校验通过（头部与产物末块摘要一致）"
  echo "WRITE_VERIFIED=1"
  echo "- 刷写完成，必须重启后才会生效"
else
  echo "- 已生成修补镜像：new-boot.img"
  echo "- 请用 fastboot flash boot new-boot.img（或对应 init_boot）刷入"
fi

echo "- 完成：SuperKey 已写入内核，KPM 能力已就绪"
true
