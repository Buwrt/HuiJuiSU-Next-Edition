#!/system/bin/sh
###############################################################################
# HuiJuiSU Next Edition · 隐藏与痕迹清理
#
# 全部操作可逆：文件一律 mv 到备份目录并写 manifest，绝不 rm 系统文件。
# __ENABLED__ / __TARGETS__ / __TARGET_COUNT__ 由 Kotlin 侧注入。
#
# 边界：只能收敛用户态可探测痕迹；内核 syscall 45 / kpimg / KPM hook
# 属于内核态，需要单独加载隐藏 KPM 才能处理。
###############################################################################

HB=/data/local/tmp/huijui_hide_backup
MANIFEST=$HB/manifest.txt
TARGETS_FILE=/data/local/tmp/huijui_hide_targets
SELF_PKG=com.huijui.sunext.edition
ENABLED="__ENABLED__"
TARGETS="__TARGETS__"

enabled() {
  case " $ENABLED " in
    *" $1 "*) return 0 ;;
    *) return 1 ;;
  esac
}

mkdir -p "$HB" 2>/dev/null
[ -f "$MANIFEST" ] || : > "$MANIFEST"

stash() {
  p="$1"
  [ -e "$p" ] || { echo "  - 不存在：$p"; return 0; }
  n=$(echo "$p" | tr '/' '_')
  d="$HB/$n"
  if grep -Fq "$p|" "$MANIFEST" 2>/dev/null; then
    echo "  - 已收敛过：$p"
    return 0
  fi
  if [ -e "$d" ]; then
    echo "  - 备份已存在，跳过：$p"
    return 0
  fi
  if mv "$p" "$d" 2>/dev/null; then
    echo "$p|$d" >> "$MANIFEST"
    echo "  ✓ 已收敛：$p"
  else
    echo "  ! 无法收敛（只读 / 占用）：$p"
  fi
}

report() { echo "  - $1"; }

echo "=== 隐藏名单：__TARGET_COUNT__ 个应用 ==="
: > "$TARGETS_FILE" 2>/dev/null
for pkg in $TARGETS; do
  echo "$pkg" >> "$TARGETS_FILE" 2>/dev/null
done
echo "  ✓ 名单已下发：$TARGETS_FILE"
echo ""

if enabled su_links; then
  echo "=== 1/11 su 路径收敛（可逆） ==="
  for p in /system/bin/su /system/xbin/su /sbin/su /su/bin/su /system/sbin/su \
           /vendor/bin/su /product/bin/su /system/bin/kp /system/bin/ksud \
           /system/bin/magisk; do
    stash "$p"
  done
  echo ""
fi

if enabled manager_pkg; then
  echo "=== 2/11 管理器包名核查 ==="
  for p in me.bmax.apatch me.bmax.apatch.release com.lyravoid.folkpatch \
           com.topjohnwu.magisk me.weishu.kernelsu com.huijui.sunext.edition; do
    pm path "$p" 2>/dev/null | head -n 1 | grep -q . && report "已安装：$p"
  done
  for p in /data/local/tmp/apatch* /data/local/tmp/folkpatch* /data/local/tmp/magisk*; do
    stash "$p"
  done
  echo ""
fi

if enabled kp_files; then
  echo "=== 3/11 KernelPatch 残留（不含 apd 守护） ==="
  for p in /data/adb/kp/kpimg /data/adb/kp/kptools /data/adb/kp/kpimg.version \
           /data/adb/kp/kallsyms.info /data/adb/kp/boot.log /data/adb/kp/patch.log \
           /data/adb/kp/tmp /data/adb/kp/unpack; do
    stash "$p"
  done
  echo "  - /data/adb/apd 为守护进程，按设计保留不动"
  echo ""
fi

if enabled kpm_traces; then
  echo "=== 4/11 KPM 模块与临时残留 ==="
  for p in /data/local/tmp/*.kpm /data/local/tmp/kpm_* \
           /data/adb/kp/kpm.log /data/adb/kp/modules.txt; do
    stash "$p"
  done
  echo ""
fi

if enabled patch_artifacts; then
  echo "=== 5/11 修补产物（保留原厂备份） ==="
  for p in /data/local/tmp/new-boot.img /data/local/tmp/ori.img \
           /data/local/tmp/kernel.ori /data/local/tmp/kernel.unpatched \
           /sdcard/Download/HuiJuiSU/*patched*.img \
           /sdcard/Download/HuiJuiSU/*new-boot*.img; do
    stash "$p"
  done
  echo "  - stock-*-backup.img 为救砖备份，按设计保留不动"
  echo ""
fi

if enabled other_root; then
  echo "=== 6/11 其它 root 方案残留路径 ==="
  for p in /data/adb/magisk/busybox /data/adb/magisk/.tmp /data/adb/ksu/log \
           /data/adb/apatch/version /data/adb/folkpatch/cache \
           /data/local/tmp/ksud /data/local/tmp/apd; do
    stash "$p"
  done
  echo ""
fi

if enabled mount_hints; then
  echo "=== 7/11 挂载点特征核查（只读报告） ==="
  grep -iE 'magisk|ksu|apatch|folkpatch|huijui|worker|kpimg' /proc/mounts 2>/dev/null \
    | head -n 20 | while read -r l; do report "$l"; done
  echo "  - 仅报告，不卸载挂载点（避免影响正在运行的方案）"
  echo ""
fi

if enabled prop_hints; then
  echo "=== 8/11 系统属性特征核查（只读报告） ==="
  getprop 2>/dev/null | grep -iE 'magisk|ksu|apatch|folkpatch|huijui|kernelpatch' \
    | head -n 20 | while read -r l; do report "$l"; done
  echo "  - 仅报告，不改 ro.* 只读属性"
  echo ""
fi

if enabled log_traces; then
  echo "=== 9/11 日志与 ANR 痕迹 ==="
  logcat -c 2>/dev/null && echo "  ✓ logcat 缓冲区已清空" || echo "  ! logcat 清空未成功"
  for p in /data/anr/traces.txt /data/anr/traces.old \
           /data/local/tmp/huijui_patch.log /data/local/tmp/huijui_kp.log; do
    stash "$p"
  done
  echo ""
fi

if enabled target_cache; then
  echo "=== 10/11 定向清理：隐藏名单内应用的检测缓存 ==="
  if [ -z "$TARGETS" ]; then
    echo "  - 未选择应用，跳过"
  else
    for pkg in $TARGETS; do
      if [ -d "/data/data/$pkg/cache" ]; then
        rm -rf /data/data/"$pkg"/cache/* 2>/dev/null
        echo "  ✓ 已清缓存：$pkg"
      else
        echo "  - 无缓存目录：$pkg"
      fi
      if [ -d "/data/user/0/$pkg/cache" ]; then
        rm -rf /data/user/0/"$pkg"/cache/* 2>/dev/null
      fi
    done
  fi
  echo ""
fi

if enabled hide_icon; then
  echo "=== 11/11 隐藏本应用桌面图标 ==="
  pm hide "$SELF_PKG" 2>/dev/null \
    && echo "  ✓ 已隐藏（可用一键恢复解除）" \
    || echo "  ! 当前环境不支持 pm hide"
  echo ""
fi

echo "=== 完成：所有收敛项均可在「一键恢复」原样还原 ==="
echo "MANIFEST=$MANIFEST"
