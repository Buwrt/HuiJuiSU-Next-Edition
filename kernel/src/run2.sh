#!/system/bin/sh
KO=/data/local/tmp/huijui_test_ready.ko
LD=/data/local/tmp/huijui_loader
OUT=/data/local/tmp/huijui_loader_run.txt
VM="$(uname -r) SMP preempt mod_unload modversions aarch64"

: > "$OUT"
echo "VM=$VM" >> "$OUT"
dmesg -c >/dev/null 2>&1
"$LD" -v "$KO" "$VM" >> "$OUT" 2>&1
echo "loader rc=$?" >> "$OUT"
dmesg | grep -iE 'unknown symbol|disagrees|version magic|huijui|module' >> "$OUT" 2>&1
ls -l /dev/huijui >> "$OUT" 2>&1
cat "$OUT"
