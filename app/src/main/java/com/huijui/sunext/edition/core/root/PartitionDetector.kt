package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bounded, uncached, read-only discovery shared by UI, backup and writes. */
object PartitionDetector {
    suspend fun detect(): PartitionLayout.Snapshot = withContext(Dispatchers.IO) {
        val result = InstallIo.run(scanCommand, 25_000)
        PartitionLayout.parse(result.output, result.ok)
    }

    // Enumerate only known alias locations and currently mapped device-mapper nodes.
    // Never mount, change read-only flags, create mappings or modify super metadata.
    internal val scanCommand = """
        test "${'$'}(id -u)" = 0 || exit 1
        printf 'HUI_PARTITIONS_V1\n'
        for hui_key in ro.boot.slot_suffix ro.boot.slot ro.build.ab_update ro.boot.dynamic_partitions ro.boot.dynamic_partitions_retrofit ro.virtual_ab.enabled; do
            hui_value=${'$'}(getprop "${'$'}hui_key") || exit 1
            printf 'P\t%s\t%s\n' "${'$'}hui_key" "${'$'}hui_value"
        done
        hui_count=0
        hui_emit() {
            test -b "${'$'}hui_path" || return 0
            hui_real=${'$'}(readlink -f "${'$'}hui_path") || exit 1
            hui_node=${'$'}{hui_real##*/}
            hui_bytes=${'$'}(blockdev --getsize64 "${'$'}hui_path" 2>/dev/null) || hui_bytes=0
            case "${'$'}hui_bytes" in ''|*[!0-9]*) hui_bytes=0;; esac
            if test "${'$'}hui_bytes" = 0; then
                hui_sectors=${'$'}(cat "/sys/class/block/${'$'}hui_node/size" 2>/dev/null) || hui_sectors=0
                case "${'$'}hui_sectors" in ''|*[!0-9]*) hui_sectors=0;; esac
                if test "${'$'}{#hui_sectors}" -lt 16; then hui_bytes=${'$'}((hui_sectors * 512)); fi
            fi
            hui_ro=${'$'}(cat "/sys/class/block/${'$'}hui_node/ro" 2>/dev/null) || hui_ro=?
            case "${'$'}hui_ro" in 0|1) ;; *) hui_ro=?;; esac
            hui_count=${'$'}((hui_count + 1))
            test "${'$'}hui_count" -le 1024 || exit 1
            printf 'B\t%s\t%s\t%s\t%s\t%s\n' "${'$'}hui_name" "${'$'}hui_path" "${'$'}hui_real" "${'$'}hui_bytes" "${'$'}hui_ro"
        }
        for hui_dir in /dev/block/by-name /dev/block/bootdevice/by-name /dev/block/platform/*/by-name /dev/block/platform/*/*/by-name /dev/block/platform/*/*/*/by-name /dev/block/platform/*/*/*/*/by-name /dev/block/mapper; do
            test -d "${'$'}hui_dir" || continue
            test -r "${'$'}hui_dir" && test -x "${'$'}hui_dir" || exit 1
            for hui_path in "${'$'}hui_dir"/*; do
                hui_name=${'$'}{hui_path##*/}
                hui_emit
            done
        done
        for hui_dm in /sys/class/block/dm-*; do
            test -d "${'$'}hui_dm" || continue
            hui_name=${'$'}(cat "${'$'}hui_dm/dm/name" 2>/dev/null) || continue
            hui_path=/dev/block/${'$'}{hui_dm##*/}
            hui_emit
        done
        for hui_key in ro.boot.slot_suffix ro.boot.slot; do
            hui_value=${'$'}(getprop "${'$'}hui_key") || exit 1
            printf 'Q\t%s\t%s\n' "${'$'}hui_key" "${'$'}hui_value"
        done
        printf 'HUI_PARTITIONS_END\n'
    """.trimIndent()
}
