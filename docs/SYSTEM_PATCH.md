# 系统补丁（APD）与内核补丁的区别

> 独立性提示：本层属于 **L2 系统层**，当前使用上游 APatch 的 `libapd.so`，
> 与内核补丁的 `hj1.*` 专属隔离不同，设备级共享路径无法隔离。
> 三级独立性的定义与达成路线见 `docs/INDEPENDENCE.md`。

## 用户看到的现象

FolkPatch / APatch 首页有一块「**系统补丁**」，显示「未安装」+「安装」按钮，
下面信息卡有「管理器版本 / 内核补丁版本 / su 可执行文件 / 设备 / 内核版本」。
本项目此前没有这一块，原因不是漏了个 UI，而是**少了一整层二进制与状态机**。

## 两层补丁，别混为一谈

| | 内核补丁 | 系统补丁 |
| --- | --- | --- |
| 英文名 | KernelPatch | Android Patch / APD |
| 载体 | `kpimg` 注入 boot 内核镜像 | `libapd.so` 释放到 `/data/adb/apd` |
| 安装方式 | 修补 boot → fastboot / App 内刷入 → 重启 | App 内借 Root 复制文件，不需重启 |
| 提供什么 | SuperCall(syscall 45)、内核级 su、KPM | `/system/bin/su` 兼容入口、APM 系统模块、magiskpolicy/resetprop/busybox |
| 状态判定 | SuperCall HELLO + 版本码 | 比对 APK 内置 apd 与落盘 apd 的 SHA256 |
| 本项目此前 | ✅ 已做（kpimg / kptools 由 CI 从 KernelPatch 0.13.9 拉取） | ❌ 没有 |

FolkPatch 的 `res/values-zh-rCN/strings.xml` 里 `android_patch = 系统补丁`、
`apm_not_installed = 未安装系统补丁`，`APatchApp.installApatch()` 把
`nativeLibraryDir/libapd.so` 复制到 `/data/adb/apd` 并 chmod/ln/restorecon，
状态机 `ANDROIDPATCH_NOT_INSTALLED / INSTALLED / NEED_UPDATE` 靠
`Version.getBundledApdSha256()` 与 `getInstalledApdSha256()` 比对。
本项目按同一语义实现，但**不复制 FolkPatch 的代码**。

## 本轮补齐

| 文件 | 作用 |
| --- | --- |
| `SystemPatchManager.kt`（新） | 状态、安装、卸载、回读校验、可选工具释放、管理器版本读取 |
| `SystemPatchCard.kt`（新） | 首页「系统补丁」卡：未安装 / 已安装 / 需更新 / 不可用 + 安装按钮 + 日志 |
| `ToolboxScreen.kt` | 插入卡片；信息卡补「管理器版本 / 内核补丁版本 / su 可执行文件」 |
| `KernelPatchBackend.kt` | 暴露 `kernelPatchVersion()` 供信息卡 |
| `build.yml` | CI 从 APatch 官方 Release APK 提取 `libapd.so` 等，多 tag 兜底，不入库 |

### 状态机（绝不伪造成功）

- `UNAVAILABLE`：APK 内没有 `libapd.so`（CI 未能从上游提取）→ 明确说明，按钮不出现
- `NOT_INSTALLED`：`/data/adb/apd` 不存在或读不到 → 「安装」
- `NEED_UPDATE`：落盘 apd 与内置 apd 摘要不一致 → 「更新」
- `INSTALLED`：两者摘要一致 → 「重新安装 / 卸载」

安装命令全 `&&` 链，任何一步失败即返回非 0；最后再跑一次
`sha256sum /data/adb/apd` **回读**，摘要一致才算成功。
`su_path` 与 `restorecon` 作为补充配置单独执行、失败不致命并如实记录。
**不执行** `magiskpolicy --magisk --live`：避免改动系统 SELinux 策略带来风险。

### 二进制来源

`apd` 由 APatch 用 Rust/NDK 编译，官方 Git 仓库不提交二进制，只能从
Release APK 里取。CI 依次尝试 `11289 / 11282 / 11224 / 11219`，
`unzip -p <apk> lib/arm64-v8a/libapd.so` 写入 `jniLibs/arm64-v8a/`，
与 kpimg 一样遵循「**上游二进制不入库、CI 拉取、不修改**」。
`useLegacyPackaging=true` 保证系统解压到 `nativeLibraryDir`。
全部候选都取不到时，双包构建不中断，系统补丁状态为 `UNAVAILABLE`，
安装按钮明确说明原因——不会假装装上了。

## ⚠️ 必须说清的边界

**`/data/adb/apd` 与 `/data/adb/ap/` 是设备级共享路径**，apd 二进制内部把
这些路径硬编码，改不了。所以 APatch / FolkPatch / 本应用三者点「安装」
会互相覆盖，系统补丁**做不到**像内核补丁那样靠 `hj1.*` 专属 SuperKey 隔离。
内核补丁的隔离仍然有效：对方认证不过本应用修补的 boot。

UI 卡片与执行日志都原样写出这一点，不夸大。

## 不变

上游仍是 `bmax121/APatch`（非 KernelSU 下游）；kpimg/kptools 仍来自
KernelPatch 0.13.9 官方 Release；专属派生密钥、一键独立化、内核级隐藏、
双模式、自签密钥、debug+release 双包、v1.0.0 资产策略全部不动。
