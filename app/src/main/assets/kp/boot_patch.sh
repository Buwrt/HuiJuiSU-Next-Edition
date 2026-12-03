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

# 取文件前 4KB 的摘要。只比头部即可判定「是否真的写进分区」，
# 避免整镜像读取；md5sum 为主，老 toybox 无 md5sum 时回退 cksum。
hash_head() {
  local h
  h=$(dd if="$1" bs=4096 count=1 2>/dev/null | md5sum 2>/dev/null | cut -d' ' -f1)
  [ -n "$h" ] || h=$(dd if="$1" bs=4096 count=1 2>/dev/null | cksum 2>/dev/null | cut -d' ' -f1)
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

  echo "- 刷回 $BOOTIMAGE"
  flash_image new-boot.img "$BOOTIMAGE" || abort "刷写失败，请用 stock-backup.img 恢复原厂 boot"

  # 写后校验：dd 返回 0 不代表内容落盘（只读分区 / AVB / 缓存都可能骗过）。
  # 比对分区头部与产物头部，不一致就明确报错，绝不假装成功让用户去重启。
  echo "- 写后校验分区内容"
  _ref=$(hash_head new-boot.img)
  _dev=$(hash_head "$BOOTIMAGE")
  [ -n "$_ref" ] && [ "$_ref" = "$_dev" ] || \
    abort "写后校验失败：分区内容与产物不一致，请勿重启，立即用 stock-backup.img 恢复原厂 boot"
  echo "- 写后校验通过（分区头部摘要一致）"
  echo "WRITE_VERIFIED=1"
  echo "- 刷写完成，必须重启后才会生效"
else
  echo "- 已生成修补镜像：new-boot.img"
  echo "- 请用 fastboot flash boot new-boot.img（或对应 init_boot）刷入"
fi

echo "- 完成：SuperKey 已写入内核，KPM 能力已就绪"
true
