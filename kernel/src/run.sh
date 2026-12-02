#!/system/bin/sh
KO=/data/local/tmp/huijui_test_ready.ko
OUT=/data/local/tmp/huijui_probe.txt

: > "$OUT"
echo "== 1. 文件 =="                       >> "$OUT"
ls -l "$KO"                                >> "$OUT" 2>&1
md5sum "$KO"                               >> "$OUT" 2>&1

echo "== 2. 设备 vermagic =="              >> "$OUT"
uname -r                                   >> "$OUT" 2>&1

echo "== 3. 清空 kmsg 后 insmod =="        >> "$OUT"
dmesg -c >/dev/null 2>&1
insmod "$KO"                               >> "$OUT" 2>&1
echo "insmod rc=$?"                        >> "$OUT"
dmesg | grep -iE 'unknown symbol|disagrees|version magic|huijui|no such file' >> "$OUT" 2>&1
echo "== 4. 节点 =="                       >> "$OUT"
ls -l /dev/huijui                          >> "$OUT" 2>&1
cat "$OUT"
