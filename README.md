# Hypriv

内核级 Root 管理器与系统工具箱 · HuiJuiSU Next Edition

Hypriv 是使用 Kotlin、Jetpack Compose 和 Material 3 构建的 Android 内核级 Root 管理器，将内核 Root 状态与 SuperCall 认证、超级用户授权、KPM 内核模块管理、启动镜像修补、系统工具、外观配置和本地诊断整合在统一的玻璃界面中。工程名与包名保留原有标识，应用显示名称为 **Hypriv**。

**当前定位：基于 KernelPatch / APatch 血统的内核级 Root 管理器（开发与真机验收阶段）。** Root 由注入原厂 `boot`（或少数设备的 `init_boot`）内核镜像的 `kpimg` 在内核态提供；管理器经 `SuperCall(syscall 45)` + 用户 SuperKey 认证，直接读写内核 su allow list、管理 KPM 内核补丁模块、执行内核级隐藏。安装 APK 本身不会取得 Root，需先在本应用「修补 / 安装」页生成并刷回修补后的启动镜像、重启并完成 SuperCall 验收。

运行形态由 `KernelPatchMode` 统一判定，是全项目唯一的身份入口：`MANAGER`（内核由本应用修补并刷入，专属派生密钥隔离，完整的独立内核级 Root 管理器）、`COMPANION`（外部 APatch / FolkPatch 修补的内核，能力全部开放但如实标注为辅助器）、`OFFLINE`（SuperCall 未认证）。仓库内 `kernel/` 的 HUI LKM 与 `assets/exploit/*.ko` 是历史资产，仅提供 `status` / `affinity`，其 `root_provider: none` 字段**只描述这些历史模块，不代表本项目的 Root 能力**；它们已降级为兼容探测，不再是 Root 提供者。

`kpimg` / `kptools` 为上游 KernelPatch 预编译二进制，不入库，由 CI 从官方 Release 拉取（见 `kernel/tools/fetch_kernelpatch.py`）。目前尚无本轮真机刷入、重启验收与全设备兼容的结论；所有 Root 状态均以运行时 SuperCall 回读为准。

## 功能概览

| 区域 | 现有功能 | 使用边界 |
| --- | --- | --- |
| 主页 | Root 来源与最近检查结果、下一步提示、常用任务、设备信息 | 过期或未确认状态会要求重新检查；不将缓存名单当作授权成功 |
| 应用授权 | 真实枚举已安装应用；内核 su allow list 的授权 / 撤销与写入后回读校验 | KernelPatch 主通道已接入（SuperCall 直写内核名单）；Magisk 走 `magisk --sqlite` 并回读校验；外部内核为辅助器形态，名单与该内核同域 |
| 模块管理 | 当前模块列表、ZIP 安装流程、启停和移除入口、模块 WebUI | 依赖已授权的 Root 和后端能力；WebUI 文件访问受限；不保证任意模块兼容 |
| 系统工具 | Root / 权限审计、应用管理、快捷指令、CPU 状态与调度、系统调优、分区备份等入口 | 每项操作受实际权限、系统接口与设备能力限制；存在入口不代表已经真机验证 |
| 设备检查 | 硬件信息、传感器实时读数、屏幕与触控测试 | 传感器可用性由设备决定；后台采样受生命周期约束 |
| 迁移与兼容 | 检查当前 Root 提供者、命令通道、授权接口与切换前准备情况，可分享检查结果 | 检查页本身不迁移授权、不替换内核、不卸载原管理器 |
| 外观与语言 | 静态 / 视频背景、玻璃材质、主题主色、圆角、动画、核心页面显示参数与语言设置 | 背景播放采用 Media3；不承诺所有设备的固定帧率或性能 |
| 本地维护 | 脱敏诊断预览、保存与分享、崩溃日志查看和确认清除、外观备份与恢复 | 分享前仍应检查实际内容；外观备份不包含 Root 授权、模块或壁纸文件 |

### 界面与交互

- 主页按可用宽度和系统字体大小采用 1–3 列布局，窄屏快捷入口改为横向卡片。
- 状态说明、授权数量和设备信息分别排版，长内容允许换行。
- 底部导航采用图标与标签纵向排列，适配大字体、安全区和宽屏；保留液态指示器。
- 设置开关支持整行点击与 Switch 无障碍语义；统一公共标题、返回按钮、次要文字和弹窗色调。
- 界面提供简体中文、繁体中文、英语、日语、韩语、俄语及 ZAKO 模式；翻译覆盖和排版仍需设备验收。

### 恋雪核心与历史快照

内置的恋雪核心 `v2.0Plus` 包含固定资源清单、策略说明和独立页面，用于资源校验、运行能力检查、恢复模式与专属外观设置。环境中检测到 Zygisk、LSPosed 或 HMA，不代表 Hypriv 内置或安装了这些第三方组件，也不代表隐藏或签名绕过已经实现。

外观备份使用白名单格式保存 12 项外观与语言参数，导入时校验格式和范围，不搬运设备路径、媒体文件或授权数据库。旧方舟 `.huiark` 仅保留查看与删除入口，直接覆盖恢复已停用。

## 兼容性

| 项目 | 当前工程配置 |
| --- | --- |
| 应用名 | Hypriv |
| Application ID | `com.huijui.sunext.edition` |
| 版本 | `v2` / versionCode `2` |
| Android 最低版本 | Android 8.0 / API 26 |
| compileSdk / targetSdk | 36 / 36 |
| APK 原生架构 | `arm64-v8a` |
| JVM / JDK | 17 |

API 26 是管理器的最低安装配置，不是内核模块覆盖范围。当前没有面向 x86 / x86_64 / 32 位 ARM 的 APK 原生构建配置，也不应把 ARM64 包称为 Universal。

### HUI 内核候选模块

仓库记录了下列 8 个明确的源码 / KMI 构建目标：

| Android 源码分支 | Linux 内核系列 |
| --- | --- |
| Android 12 | 5.10 |
| Android 13 | 5.10、5.15 |
| Android 14 | 5.15、6.1 |
| Android 15 | 6.6 |
| Android 16 | 6.12 |
| Android 17 | 6.18 |

这些是**历史 HUI LKM** 的候选构建目标，不代表所有运行 Android 12–17 的厂商设备均受支持。资产索引记录 `complete_matrix: true`，同时保留 `device_verified: false`；实际加载还取决于精确内核 ABI、配置、符号 CRC、CFI 与签名策略。HUI 协议 v1 模块的能力为 `status,affinity`，不提供独立的超级用户授权引擎 —— 但它**不是本项目的 Root 提供者**。

本项目的内核级 Root 由 KernelPatch 主通道提供：`kpimg` 注入内核镜像后，通过 `SuperCall(syscall 45)` 暴露 `SUPERCALL_SU` / `SU_GRANT_UID` / `SU_REVOKE_UID` / `SU_LIST` 等命令，由 `KernelPatchBackend` → `app/src/main/cpp/huijui_kp_bridge.cpp`（JNI）→ `core/root/uapi/supercall.h` 三层落地；KPM 走 `0x1020~0x1032` 命令族。能力清单、依赖边界与真机验收步骤见 [内核级 Root 管理器状态](docs/ROOT_MANAGER_STATUS.md) 与 [内核层说明](kernel/README_KernelPatch.md)。

详细构建来源、匹配要求和验证脚本见 [内核说明](kernel/README.md)。

## 工程结构

| 路径 | 内容 |
| --- | --- |
| `app/src/main/java/com/huijui/sunext/edition/MainActivity.kt` | 应用入口、导航、安全区与顶层页面容器 |
| `app/src/main/java/com/huijui/sunext/edition/feature/` | 主页、工具、应用授权、模块、设置、引导与核心页面 |
| `app/src/main/java/com/huijui/sunext/edition/core/root/` | Root 状态仓库、后端适配、命令执行、模块与镜像操作、预检策略 |
| `app/src/main/java/com/huijui/sunext/edition/core/ui/` | 公共设计、玻璃组件、主题、动效、语言与自适应布局 |
| `app/src/main/java/com/huijui/sunext/edition/core/utils/` | 设置持久化、诊断、日志、监控与守护服务 |
| `app/src/main/assets/` | 内置核心资源、原生辅助工具、内核候选模块及其元数据 |
| `core/root/native/` | C / C++ 镜像处理、JNI、命令行辅助工具、init 包装与标准模块加载工具 |
| `app/src/main/cpp/huijui_kp_bridge.cpp`、`core/root/uapi/` | KernelPatch SuperCall 的 JNI 实现与协议命令码（内核级 Root 主通道） |
| `kernel/` | 历史 HUI LKM 源码、目标矩阵、构建与校验脚本（已非 Root 提供者） |
| `app/src/test/` | JVM 单元测试与纯策略回归测试 |
| `.github/workflows/` | APK 发布构建与内核候选构建流程 |
| `docs/VALIDATION.md` | 已完成验证、证据范围、未验证项和真实截图采集要求 |

界面由 Compose 组合函数组织，业务状态通过仓库与 Flow 等机制提供；Root 操作通过命令执行与原生接口层完成。当前 Gradle 依赖中没有 libsu，不应将旧介绍中的“Libsu 引擎”作为现状。

## 本地构建

以下为 Linux / WSL 的工程构建方式。Windows 可在 Android Studio 中打开工程，或使用 `gradlew.bat` 调用相同任务；本轮验证记录来自 Linux / WSL。

准备 JDK 17、Android SDK Platform 36、NDK `26.1.10909125`、CMake（工程最低要求 3.18）及 Python 3。在 Android Studio 的 SDK Manager 安装所需组件，并通过本机 `local.properties` 的 `sdk.dir` 或本机 SDK 环境配置定位 SDK；不要提交个人路径。

仓库当前固定的构建版本为 Gradle `8.11.1`、Android Gradle Plugin `8.9.1` 和 Kotlin / Compose 编译插件 `2.2.20`。首次构建需要访问 Gradle Wrapper 所配置的下载源以及 Google / Maven Central 依赖仓库。

在仓库根目录执行：

```sh
chmod +x gradlew
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Debug APK 位于 `app/build/outputs/apk/debug/`。构建会调用 CMake，并将本次 ARM64 原生辅助工具同步到 APK 资产目录。Debug 包只用于开发验收，不是生产签名正式版；与已有安装的签名不一致时，不能直接覆盖更新。

需要单独检查内核资产时执行：

```sh
python3 kernel/tools/verify_modules.py --assets app/src/main/assets/exploit
```

或使用同一工程提供的 `:app:verifyHuiKernelAssets` Gradle 任务。构建某个内核候选需要该目标的真实源码、配置与导出符号表，操作见 [内核说明](kernel/README.md)，不需要为了修改管理器界面重新构建全部目标。

### Release 签名

本地 Release 构建读取 `KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，也支持对应的 `android.injected.signing.*` Gradle 参数。签名输入不完整或文件不存在时，Release 任务会报错，不会退回空密码或任意本地证书。

现有 GitHub Actions 发布流程使用仓库 Secret：`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，先执行内核资产验证，再构建 Release APK。APK 产物名使用 `Hypriv-arm64`。生产密钥必须由维护者安全配置；不要将密钥、密码或临时验收证书当作正式发布材料。

已有流程不等于新仓库的 CI 已运行成功。发布前需针对实际提交重新运行单元测试、Lint、构建与签名验证，并确认发布证书指纹。

## 最近验证记录

2026-11-28（Asia/Shanghai）的本地界面与赞助入口验收记录：

- `testDebugUnitTest`、`lintDebug`、`assembleDebug` 构建成功。
- 272 项 JVM 单元测试，0 失败、0 错误、0 跳过，覆盖 42 个测试类。
- Lint 0 错误、27 项警告。
- ARM64 Debug APK 的 ZIP 完整性、APK v2 签名与赞助 URL 入包检查通过。

这些结果只对应已记录的本地工作区快照，不是实际 Root、迁移、刷机、重启恢复或所有设备兼容的证明。完整证据说明、APK 摘要与待验收项目见 [验证记录](docs/VALIDATION.md)。

## 真实截图

当前尚未获得本轮可连接 Android 设备的运行截图，因此此文档没有放入概念图、伪造状态或无效图片链接。待设备连接后，计划采集主页、工具箱、模块、主题设置、迁移检查和赞助入口等实际运行画面；每张截图会记录设备、系统版本与对应构建，并保留真实的 Root / 未 Root 状态。采集场景见 [截图验收要求](docs/VALIDATION.md#真实截图采集要求)。

## 赞助支持

如果你愿意支持 Hypriv 的持续开发，可以访问 [赞助页面](https://huijui123neo.github.io/donate-site/)。应用内入口为“设置 → 关于 → 赞助支持”，通过系统浏览器打开。该入口的代码、文案与 APK 入包检查已完成，Android 上的实际浏览器交接仍待设备验证。

## 许可与第三方来源

当前仓库根目录尚无覆盖整个项目的 `LICENSE` / `COPYING` 声明。原生目录中包含具有各自许可与版权记录的第三方代码；公开源码前仍需由维护者核对整体许可、上游来源和修改记录，不能仅用一个新许可证覆盖所有文件。

已有记录包括 [LZ4](core/root/native/external/lz4/lib/LICENSE)、[bzip2](core/root/native/external/bzip2/LICENSE)、[dtc / libfdt](core/root/native/external/dtc/README.license)、[XZ / liblzma](core/root/native/external/xz/COPYING)、[Zopfli](core/root/native/external/zopfli/COPYING) 和 [AOSP mincrypt](core/root/native/external/mincrypt/NOTICE)。镜像处理代码中的 magiskboot 来源、适用许可与对应上游提交也需整理。

本文档只描述当前工程与证据，不新增、修改或替代任何已有许可。发布资料清理事项见 [验证记录](docs/VALIDATION.md#源码公开前的资料检查)。
