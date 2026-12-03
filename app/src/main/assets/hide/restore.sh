#!/system/bin/sh
###############################################################################
# HuiJuiSU Next Edition · 一键恢复
# 把 clean.sh 收敛过的文件按 manifest 原样放回，解除 pm hide。
###############################################################################

HB=/data/local/tmp/huijui_hide_backup
MANIFEST=$HB/manifest.txt
TARGETS_FILE=/data/local/tmp/huijui_hide_targets
SELF_PKG=com.huijui.sunext.edition

echo "=== 一键恢复 ==="
pm unhide "$SELF_PKG" 2>/dev/null \
  && echo "  ✓ 桌面图标已恢复" \
  || echo "  - 图标无需恢复"

if [ -f "$MANIFEST" ]; then
  n=0
  while IFS='|' read -r orig stash; do
    [ -n "$orig" ] || continue
    [ -n "$stash" ] || continue
    if [ -e "$stash" ]; then
      mkdir -p "$(dirname "$orig")" 2>/dev/null
      if mv "$stash" "$orig" 2>/dev/null; then
        echo "  ✓ 已恢复：$orig"
        n=$((n + 1))
      else
        echo "  ! 恢复失败：$orig"
      fi
    else
      echo "  - 备份不存在，跳过：$orig"
    fi
  done < "$MANIFEST"
  echo "  共恢复 $n 项"
  : > "$MANIFEST"
else
  echo "  - 无收敛记录，无需恢复"
fi

rm -f "$TARGETS_FILE" 2>/dev/null
echo "=== 恢复完成 ==="
