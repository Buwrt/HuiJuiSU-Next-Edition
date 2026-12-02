#!/system/bin/sh
MODDIR=${0%/*}
LOG_FILE="/data/local/tmp/hui_boot.log"

KVER=$(uname -r)
echo "--- HUI Boot Sequence ---" > $LOG_FILE
echo "Kernel Version: $KVER" >> $LOG_FILE

# 提取主版本号，比如 6.12 或 5.10
MAIN_VER=$(echo "$KVER" | grep -oE '^[0-9]+\.[0-9]+')
echo "Extracted Main Version: $MAIN_VER" >> $LOG_FILE

KO_FILE="$MODDIR/hui_${MAIN_VER}.ko"

if [ -f "$KO_FILE" ]; then
    echo "[+] Selected module: $KO_FILE" >> $LOG_FILE
    chcon u:object_r:system_file:s0 "$KO_FILE"
    insmod "$KO_FILE"
    
    if [ $? -eq 0 ]; then
        echo "[+] Module loaded successfully!" >> $LOG_FILE
    else
        echo "[-] Failed to load module." >> $LOG_FILE
    fi
else
    echo "[-] Exact match not found for $MAIN_VER, trying fallback..." >> $LOG_FILE
    for f in $MODDIR/hui_*.ko; do
        insmod "$f" && echo "[+] Fallback loaded: $f" >> $LOG_FILE && break
    done
fi
