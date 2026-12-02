# Root 内核层改造说明（第一阶段）

> 本轮只改 Root 内核部分。UI、包名 `com.huijui.sunext.edition`、应用名 Hypriv、
> 版本号、语言系统、主题、`README.md`、发布工作流 `build.yml`、
> `app/build.gradle.kts`、`core/root/native/CMakeLists.txt`、`kernel/src/` 源码
> **一律未改动**。

## 一、改造目标

把仓库从「HUI LKM + KSU 兼容、root_provider: none」切换成 **APatch / KernelPatch 系内核级 Root 管理器**：

- 用户只刷修补过的 `boot`（或少数设备的 `init_boot`）即可获得 root；
- 不修改 ramdisk、不注入 init、不需要设备内核源码、不编译 `.ko`；
- 管理器可加载 / 卸载 / 控制 **KPM**（内核补丁模块）；
- 上游血统为 `bmax121/APatch`，与 FolkPatch 一致，**不是 KernelSU 下游**。

## 二、实际改动

### 内核协议层

| 文件 | 作用 |
| --- | --- |
| `core/root/uapi/scdefs.h` | 移植 APatch 的 SuperCall 命令码（`0x1010` su、`0x1020~0x1032` KPM 等） |
| `core/root/uapi/supercall.h` | SuperCall 内联封装；**删除空 key 回退 `sc_ready("su")`** |
| `app/src/main/cpp/kp_version.h` | KernelPatch 版本码 `0.13.9`，必须与 kpimg 一致 |

### JNI 与构建

| 文件 | 作用 |
| --- | --- |
| `app/src/main/cpp/huijui_kp_bridge.cpp` | 新增 `libhuijui_kp.so`：ready / su / 授权 / KPM 全套 native 方法 |
| `app/src/main/cpp/CMakeLists.txt` | 新增主通道库；保留 KSU 兼容库但降级 |
| `app/src/main/cpp/huijui_ksu_bridge.cpp` | 移除 `escalateRoot` 主动提权，只留只读兼容探测 |

### Kotlin Root 后端

| 文件 | 作用 |
| --- | --- |
| `KernelPatchNatives.kt` | JNI 声明与安全包装 |
| `SuperKeyVault.kt` | AndroidKeyStore AES-256-GCM 加密保存 SuperKey，拒绝弱密钥 |
| `KernelPatchBackend.kt` | 原地提权、授权管理、KPM 加载/卸载/控制/列表、SuperKey 轮换 |
| `KernelPatchBootPatcher.kt` | 释放内核资产、修补镜像、导出/刷写、定位启动分区 |
| `RootExec.kt` | `ensureRoot()` 改走 KernelPatch 原地提权（**唯一接线点**） |
| `HuiRootBackend.kt` | 标注血统切换，暴露 `kernelPatchActive()` |
| `RootManagerDetector.kt` | KernelPatch 就绪时优先认定为本管理器 |

### 启动镜像脚本与资产

| 文件 | 作用 |
| --- | --- |
| `app/src/main/assets/kp/util_functions.sh` | 精简版分区定位 / 刷写函数（去掉 Magisk 安装逻辑） |
| `app/src/main/assets/kp/boot_extract.sh` | 定位 `boot` / `init_boot` 分区与当前槽位 |
| `app/src/main/assets/kp/boot_patch.sh` | 解包 → 校验 KALLSYMS → 注入 kpimg → 重打包 → 导出/刷写 |
| `app/src/main/assets/kp/boot_unpatch.sh` | 撤销内核补丁 / 恢复原厂镜像 |
| `app/src/main/assets/kp/.gitignore` | 忽略下载型二进制与修补产物 |
| `kernel/tools/fetch_kernelpatch.py` | 从 KernelPatch release 拉取 kpimg / kptools / 各 KMI `.ko` |
| `kernel/README_KernelPatch.md` | 说明 HUI LKM 降级 |
| `UPSTREAM.md` | 上游血统声明 |

## 三、安全修复（重点）

FolkPatch 4.3 ~ V5.0-KP-0.13.8 因移除前端 SuperKey 输入、却在工具链里保留
硬编码默认 `"su"`，导致任意本地进程可用 `supercall(45, "su", ...)` 直接提权。
本项目针对性处理：

1. `boot_patch.sh` 强制 SuperKey：非空、8–63 位、拒绝 `su` / `superkey` /
   `12345678` / `password` 等默认口令、只允许 `[A-Za-z0-9_.-]`；
2. **永远显式传 `-S "$SUPERKEY"`**，绝不省略该参数（省略即写入固定指纹）；
3. `supercall.h` / JNI 双层校验 key，空 key 直接 `-EINVAL`，不回退 `"su"`；
4. SuperKey 用 AndroidKeyStore 加密保存，源码与 assets 不含任何默认密钥。

## 四、boot / init_boot 口径

社区资料互相矛盾，这里按内核实际布局处理：

- **标准 GKI（Android 13+）**：kernel 仍在 `boot` 分区，`init_boot` 只放 ramdisk → **默认补 `boot`**；
- **Android 12 及更早**：`boot.img` 同时含 kernel 与 ramdisk → 补 `boot`；
- **少数非标准布局**：仅当找不到独立 `boot` 分区时才回退 `init_boot`；
- `boot_patch.sh` 会再做一次「解出的镜像是否真的含 kernel」校验：
  `init_boot` 无 kernel 时**直接拒绝并中止**，避免刷砖。

## 五、本轮明确未做（下一阶段）

- 未改 UI / 文案：状态页目前仍可能显示「兼容模式」，文案适配在 UI 阶段处理；
- 未改 `app/build.gradle.kts`：kpimg / kptools 目前由 `fetch_kernelpatch.py`
  手动拉取，尚未接入 `preBuild` 自动下载；
- 未接入 APM 守护进程（`apd`）：KPM 已可用，APM 模块体系在下一阶段；
- 未生成 debug / release APK，未配置双签名；
- 未推送到 `Buwrt/HuiJuiSU-Next-Edition` 与私库 `-1`，未建立 GitHub 端 fork 关系；
- 无真机刷机 / 重启 / KPM 加载验收，所有结论以源码与上游协议为准。

## 六、构建前必做

```bash
python3 kernel/tools/fetch_kernelpatch.py --version 0.13.9
```

该脚本会把 `kpimg`、`kptools` 放到 `app/src/main/assets/kp/`，并同步
`app/src/main/cpp/kp_version.h`。**版本必须与 APK 内 kpimg 完全一致**，
否则 SuperCall 会被内核以版本不符拒绝。
