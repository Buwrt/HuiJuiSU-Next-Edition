# 「写后校验失败：分区内容与产物不一致」排错与修复

## 先给结论：修补没坏，坏的是刷写与校验这一段

日志要分段读：

| 日志 | 含义 |
| --- | --- |
| `[+] patch done: kernel` | kpimg 已成功注入内核 |
| `[+] root superkey hash: f036fd…` | `hj1.*` 专属派生 SuperKey 已写入 |
| `[+] Repack completed: new-boot.img` | 修补产物已完整生成 |
| `- 刷前备份原厂镜像` + `STOCK_BACKUP=…/stock-backup.img` | 原厂 boot 已备份，**有救砖文件** |
| `- 刷回 /dev/block/sdc39` | 执行了 dd |
| `- 写后校验失败：分区内容与产物不一致` | 分区头部 4KB 摘要 ≠ 产物头部 4KB 摘要 |

也就是说 **修补 100% 成功**，失败点是「写进 boot 分区后读回来对不上」。
App 因此没有落 `PENDING_REBOOT`，也没有引导重启，这个保护是对的。

## 我上一版代码里确实有 bug（三个）

对照 `app/src/main/assets/kp/util_functions.sh` 的旧 `flash_image()`：

```sh
eval "$CMD1" | dd of="$2" ... 2>/dev/null
sync
return 0          # ← 无条件成功
```

1. **dd 的 stderr 被 `2>/dev/null` 吞掉**：写保护、`ENOSPC`、短写、只读分区全都看不见。
2. **管道退出码只取 dd**：`cat` / 解压失败会被吞。
3. **函数末尾无条件 `return 0`**：即便 dd 返回非 0，`flash_image` 仍报成功，
   所以日志里从来不会出现「刷写失败」，只会一路走到「写后校验失败」。

另外两个问题：

- **容量检查形同虚设**：旧代码只在 `blockdev --getsize64` 同时取到产物和分区大小时
  才比较；部分 ROM 的 toybox 返回空，检查被直接跳过。
- **失败后不回滚**：只丢一句「请勿重启，立即用 `stock-backup.img` 恢复原厂 boot」，
  可此时分区可能已经被写了一半，让用户手动 dd 既不现实也不安全。
- Kotlin 侧还写着「**原厂镜像未改动**」——**这是错的**，dd 已经执行过了。

## 日志里的数字在提示什么

```
[+] vbmeta_offset=22978560, vbmeta_size=1600, shift=-712704
[+] - Preserved original AVB metadata at offset 22265856
```

`22978560 − 22265856 = 712704`。kptools 重打包把 AVB footer 往后挪了约
712704 字节，也就是 **新镜像比原镜像大了一截**。若接近或超过 boot 分区容量，
dd 会写超界；旧版既没挡住，也没把错误报出来。这是最值得先排查的一项，
但无论真因是「产物超界 / 分区只读 / 块设备缓存」，修复方式都是同一套：
刷前挡住、dd 如实上报、失败自动回滚。

## 本轮修改

### `util_functions.sh`

- 新增 `part_size()`：三路兜底取分区字节数
  （`blockdev --getsize64` → `/sys/class/block/<name>/size × 512` → `/proc/partitions`）；
  取不到就明确报「无法确定分区大小」，绝不假装检查过。
- `flash_image()` 重写：
  - 不再用 `eval | dd` 管道，直接用 `dd if=产物 of=分区`
  - 捕获 dd 的 stderr 与退出码，打印 `FLASH_DD_RC` / `FLASH_DD_ERR` / `FLASH_FAIL`
  - 产物 > 分区一律 `return 3`，禁止截断刷入
  - `blockdev --setrw` + `getro` 双重只读判定
  - 写完 `sync` + `blockdev --flushbufs`
  - 返回码：0 成功 / 2 只读 / 3 放不进 / 4 dd 失败 / 5 导出失败

### `boot_patch.sh`

- 刷前打印 `IMG_SZ` / `PART_SZ` / `BACKUP_SZ` 并做容量预检；
  **超界时原厂分区一个字节都不会被写入**，并提示改走导出 + fastboot。
- 校验从「只比头部 4KB」升级为「头部 + 产物覆盖范围内的末块」两段比对，
  并打印 `HEAD_REF/HEAD_DEV`、`TAIL_REF/TAIL_DEV`，日志可直接定位。
- 写后 `sync` → `flushbufs` → `sleep 1` 再读，避开块设备缓存的假阴性。
- **新增 `rollback_and_exit()`**：校验或 dd 失败时立刻用刚备份的原厂镜像写回，
  再次回读校验，上报 `ROLLBACK_OK=1` / `ROLLBACK_FAILED=1` 与 `FAIL_REASON`。
  不再把「手动恢复」丢给用户。
- 明确输出 `WRITE_VERIFIED=0`，绝不假装成功。

### `boot_restore.sh`（新增）

独立化失败 / 自动回滚失败 / 重启验收失败后的 **App 内自救脚本**：
校验备份 ≤ 分区、写回、`sync`/`flushbufs`、回读头部摘要，
上报 `RESTORE_OK=1` / `RESTORE_FAILED=1`。

### Kotlin

- `KernelPatchBootPatcher.PatchResult` 增加 `rollbackOk` 与 `diagnostic`；
  `flash()` 解析脚本标记，把 `IMG_SZ/PART_SZ/FLASH_DD_RC/HEAD_*/FAIL_REASON/…`
  带进 UI，按回滚结果给结论。
- 刷写**之前**就把目标分区写进 prefs，失败后也能自动恢复。
- `clean()` 不再删除 `stock-backup.img` / `ori.img`；首次刷写前额外冻结一份
  `stock-backup.safe.img`——否则用户重试时脚本读到的「原厂备份」其实已经是
  被写过一次的分区。
- 新增 `IndependentInstaller.restoreStock()`，安装页三类失败态都加
  「恢复原厂 boot（写回刷前备份）」按钮。
- 删掉「原厂镜像未改动」这句错误陈述。

## 你现在这台设备该怎么办

⚠️ **先别重启**。这次用的是旧包，它没有自动回滚，boot 分区内容目前不确定。

1. 装本轮 v1.0.0 最新包（同名覆盖，debug / release 不能互盖）
2. 进「安装」页 → 点「下一步」进入执行页 → 在失败卡片上点
   **「恢复原厂 boot（写回刷前备份）」**
3. 日志出现 `RESTORE_OK=1` 才算可以安全重启；若是 `RESTORE_FAILED=1`，
   用日志里的备份路径通过电脑 fastboot / root shell 手动恢复
4. 恢复好之后，再决定要不要重试独立化：新版会先做容量预检，
   产物放不进分区会**明确拒绝刷写**并给出 `IMG_SZ` / `PART_SZ`

## 不变

上游 `bmax121/APatch` / KernelPatch 0.13.9；`kpimg`、`kptools`、`libapd.so`
仍由 CI 从官方 Release 拉取；专属派生密钥、系统补丁、授权原子写、
内核级隐藏、双包签名、v1.0.0 资产策略全部不动。
