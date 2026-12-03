# 首页 Root 状态卡 → KernelPatch 修补 / 安装入口

## 改了什么

用户点首页那张 `ROOT STATUS` 卡片（图里显示「未取得 Root / 授权 未核验」的那张），
现在直接进入 **KernelPatch 修补/安装** 模式选择页，交互与 APatch / FolkPatch 的
「安装 → KernelPatch 修补/安装」一致，但视觉全部沿用 HuiJuiSU 自己的深色玻璃体系。

| 位置 | 改动 |
| --- | --- |
| `AppRoutes.kt` | 新增 `KP_INSTALL = "kp_install"` |
| `MainActivity.kt` | 注册该路由；首页新增 `onNavigateToKpInstall`；恢复/槽位操作转交 `FLASH` 页 |
| `ToolboxScreen.kt` | `HeroStatusCard.onClick` 改为 `onNavigateToKpInstall`；未 Root 副标题改为「点此修补 boot / init_boot…」；进阶安装补一个直达入口 |
| `feature/install/KernelPatchInstallScreen.kt` | 新页面 |
| `core/root/KernelPatchBootPatcher.kt` | `prepare()` 优先释放 `kpimg.custom`，让「本地 KPimg」真正生效 |

## 页面结构（对齐 FolkPatch 第二张图，深色皮）

- 顶栏：`HuiTopBar("安装", subtitle="KERNELPATCH · BOOT / INIT_BOOT")`
- 分组 1「KernelPatch 修补/安装」（默认展开）
  - 选择要修补的镜像
  - 使用本地补丁文件 (KPimg)
  - 修补并安装
  - 安装到未激活槽位 (OTA 后)
- 分组 2「选择一个启动来恢复到引导分区」（默认折叠）
- SuperKey 输入（首次修补必填，8–63 位，加密存本机）
- 执行日志
- 底部「下一步」按钮（选中后可用）

容器用 `HuiFrostedScaffold` + `GlassCard` + `ZakoText` + `HuiIconBadge`，
配色取 `AppSettings.accentColor`，与首页状态卡同源，不是 FolkPatch 的浅色 Material。

## 每个选项实际做什么

| 选项 | 后端 |
| --- | --- |
| 选择要修补的镜像 | SAF 选 boot/init_boot → `KernelPatchBootPatcher.patch()` → 导出 `HuiJuiSU-patched-*.img` 到应用下载目录 |
| 使用本地补丁文件 (KPimg) | 复制为 `filesDir/kp/kpimg.custom` → `prepare()` 优先释放 → 再走 patch |
| 修补并安装 | 需已 Root → `resolveBootTarget()` → `flash()` 刷回当前启动分区 |
| 安装到未激活槽位 | 读 `ro.boot.slot_suffix`，把当前槽位路径换成对侧后 `flash()`；无法自动定位时转交分区刷入页 |
| 恢复引导分区 | 选原厂镜像 → 转交已有「分区刷入」页写回，不在这里裸写块设备 |

未取得 Root 时页面顶部会提示：仍可修补本地镜像并导出，刷回后重启即可获得内核级 Root。
这对应「用户只刷 boot / init_boot 就取得 root」的路径。

## 注意

- 修补必须显式提供 SuperKey；源码不含任何默认密钥。
- 自定义 KPimg 会一直生效，直到用户清除应用数据或重新选择。
- 「恢复引导分区」与「无法自动定位对侧槽位」都跳到现有刷入页，避免在模式选择页直接写块设备。

## 入口收口（第二轮）

首版只改了 `HeroStatusCard.onClick`，首页仍有两个「检查 Root」入口指向旧的
`MigrationCheckScreen`（截图里那张「迁移与兼容 / Hypriv」页），用户点「下一步」
卡或「Root 检查」快捷卡会误入只读检查页，看不到修补选项。本轮统一收口：

| 入口 | 改后落点 |
| --- | --- |
| 首页 `ROOT STATUS` 状态卡 | `KP_INSTALL` |
| 首页「下一步」引导卡（所有 `CHECK_ROOT` 分支） | `KP_INSTALL`，标签统一为「去修补 / 安装」 |
| 首页快捷卡「Root 检查」 | 改为「修补 / 安装」→ `KP_INSTALL` |
| 首页新增「兼容诊断」快捷卡 | `MIGRATION_CHECK`（标签明确只读，不误导） |
| 设置页「迁移与兼容」 | 保留，但页内第一张卡新增主按钮「去 KernelPatch 修补 / 安装」 |

这样无论从状态卡、引导卡、快捷卡还是设置页误入，都能一键到达修补/安装页；
旧的只读兼容检查仍可从「兼容诊断」和设置页进入，功能不丢失。

## 排错：`printf: Argument list too long` → 误报「未开启 CONFIG_KALLSYMS」

真机日志：
```
boot_patch.sh[68]: /system/bin/printf: Argument list too long
- 内核未开启 CONFIG_KALLSYMS，KernelPatch 无法定位符号，已停止修补
刷写失败（code=-1）
```

### 根因（三个现象，一个源头）

1. **主错误**：旧脚本把 `./kptools -i kernel -f` 的输出（部分设备会 dump 完整
   kallsyms 符号表，实测可达数百 KB ~ 数 MB）读进 shell 变量，再用
   `printf '%s\n' "$kallsyms_out" | grep -q CONFIG_KALLSYMS=y` 把整个字符串
   作为**单个 argv 参数**传给外部 `/system/bin/printf`。Linux 对单个 argv 参数有
   `MAX_ARG_STRLEN`（通常 128 KiB）硬限制，超出即 `E2BIG / Argument list too long`。
   APatch 上游用的是流式管道 `| grep`，天然规避；FolkPatch 改成变量 + printf 后
   引入了这个缺陷，本项目初版沿用了该写法。
2. **级联误报**：printf 失败 → 管道里 grep 收到空输入 → 返回 1 → 走
   `abort "内核未开启 CONFIG_KALLSYMS"`。**内核其实是开启了 KALLSYMS 的**，
   只是检查方式炸了，不是设备/内核不兼容。
3. **刷写失败 code=-1 / 日志重复两遍**：脚本 exit 1 让 `RootExec.run` 返回 -1，
   所以"刷写失败"是脚本中止的结果，并非真的写分区失败；日志重复是因为
   失败文案里塞了 `result.out.take(300)`，UI 又单独 emit 了一次完整日志。

### 修复

- `boot_patch.sh`：`./kptools -i kernel -f > kallsyms.info 2>&1`，再
  `grep -q CONFIG_KALLSYMS=y kallsyms.info`。全程走文件，不经过 argv；
  保留 rc、输出大小与失败时的前 6 行摘要便于诊断。
- `CONFIG_KALLSYMS_ALL` 检查复用同一份 `kallsyms.info`，不再对 51MB 的
  `kernel.ori` 重跑一次 `-f`。
- `KernelPatchBootPatcher`：`kallsyms.info` 加入清理清单；失败文案去掉
  `out.take(300)`，消除 UI 双份日志。
- UI：脚本输出统一以「── 脚本输出 ──」单独发一次。

本地验证（模拟 820 KB / 20002 行符号表）：旧写法 `/usr/bin/printf` 报
`Argument list too long` 且误判为"未开启"；新写法正确命中两个 config 行，
端到端生成 `new-boot.img` 完成；符号表确实缺失时仍能正确拒绝。

## 排错二：`./kptools: Permission denied` → 解包失败（退出码 1）

真机日志：
```
——开始：选择要修补的镜像
解包启动镜像
boot_patch.sh[54]: ./kptools: Permission denied
- 解包失败
内核修补失败：退出码 1
```

### 根因：两条安装路径的 SELinux 域不同

`kptools` 是 ELF 可执行文件，旧实现把它放进 `assets/kp/`、运行时释放到
`/data/user/0/<pkg>/files/kp/kptools` 再 `setExecutable(true)`。

- **「修补并安装」** 走 `RootExec.run` → **root shell 域**，可以 execve filesDir 里的
  ELF，所以上一轮能看到「Kernel size / Decompressed」等解包输出。
- **「选择要修补的镜像」** 走普通 `ProcessBuilder` → **普通 app 域**。
  Android 10+（targetSdk ≥ 29）有 **W^X** 限制：应用不能执行自己可写数据目录下的
  代码，SELinux 直接 `EACCES`，`chmod +x` 也无效。

所以这不是镜像问题、不是 kptools 损坏、也不是 SuperKey 问题；恰恰是**我们上一轮
建议用户走的「首次安装」路径**才暴露出来。

### 上游怎么做的

`bmax121/APatch` 的 `app/build.gradle.kts` 把 `kptools-android` 下载到
`app/libs/arm64-v8a/libkptools.so`，配 `jniLibs.useLegacyPackaging = true`、
`jniLibs.directories += "libs"`，脚本执行 `./lib/arm64-v8a/libkptools.so`。
即：**kptools 必须来自 `nativeLibraryDir`**——系统解压、不可写但允许执行。
本项目初版把它简化成 assets→filesDir，才踩了这个坑。

### 修复

| 位置 | 改动 |
| --- | --- |
| `.github/workflows/build.yml` | fetch 后把同一份 ELF 复制为 `app/src/main/jniLibs/arm64-v8a/libkptools.so`；归档时校验两个 APK 都含 `lib/arm64-v8a/libkptools.so` |
| `KernelPatchBootPatcher.kt` | 新增 `resolveKptools()`：优先 `applicationInfo.nativeLibraryDir/libkptools.so`，把绝对路径写入 `dir/kptools.path`；filesDir 副本仅作兜底并给出明确告警 |
| `util_functions.sh` | 统一解析 `KPTOOLS`（读 `kptools.path`；环境变量可覆盖；最后兜底 `./kptools`），不静默回退 |
| `boot_patch.sh` / `boot_unpatch.sh` | 所有 `./kptools` 改为 `"$KPTOOLS"`；不可执行时给出指向 W^X 与新版 APK 的明确报错 |

写成路径文件而不是靠环境变量，是因为普通 `ProcessBuilder` 与 root shell 两条
路径都能读到，且不引入命令转义风险。`build.gradle.kts` 原本已有
`jniLibs.useLegacyPackaging = true`，保证 native lib 会被解压而非从 APK 直接 mmap。

本地验证：三个脚本 `sh -n` 通过；模拟 `kptools.path` 指向可执行副本时，
脚本正确解析到绝对路径、完成解包→KALLSYMS→注入→重打包并产出 `new-boot.img`；
filesDir 副本保持不可执行也不再被调用。

## 排错：`导出失败：.../files/kp/new-boot.img: open failed: EACCES`

真机日志（修补全流程都成功，只在最后一步挂掉）：
```
[+] patch done: kernel
[+] Repack completed: new-boot.img
- 完成：SuperKey 已写入内核，KPM 能力已就绪
导出失败：/data/user/0/.../files/kp/new-boot.img: open failed: EACCES (Permission denied)
```

### 性质

**修补本身完全成功**（内核已注入 kpimg、SuperKey 已写入、new-boot.img 已重打包），
错的只有「把产物复制给用户」这一步。此时首页 `ROOT STATUS` 显示
**「引擎未响应」**也是正确的：su 命令可用（来自原管理器），但 KernelPatch
内核还没刷进去，SuperCall 引擎当然不会响应。这不是 UI 不显示，也不是刷机失败。

### 根因

旧导出链路把 `filesDir/kp/new-boot.img` 直接 `copyTo` 到
`getExternalFilesDir(Downloads)`。只要那份产物不带读位（部分 ROM 下
`kptools repack` 产出的文件模式如此），app 进程 `FileInputStream` 打开
**源**就 EACCES，与目标目录权限无关，所以提示「检查存储权限」是误导。

### 修复（本轮）

| 层 | 改动 |
| --- | --- |
| `boot_patch.sh` | 生成校验后 `chmod 644 new-boot.img`，从源头放开读位 |
| `KernelPatchBootPatcher` | 产物复制到 `cacheDir` 副本，导出统一从副本读（上一轮已加） |
| 安装页导出 | Android 10+ 走 `MediaStore.Downloads` → `Download/HuiJuiSU/`，旧版退回应用专属下载目录；不再依赖 `getExternalFilesDir` 直写 |
| 日志 | 打印产物绝对路径与大小；失败时给 `adb pull <路径>` 兜底，不再笼统提示存储权限 |
| 首页状态 | `HUI_STALE`（引擎未响应）副标题补「KernelPatch 内核未激活，请导出镜像并 fastboot 刷入」 |

### 用户侧

必须重新下载 v1.0.0 最新资产（同名已覆盖）。装好后点「选择要修补的镜像」，
日志应出现 `产物路径：/data/user/0/.../cache/HuiJuiSU-patched-boot.img`
→ `已导出：Download/HuiJuiSU/HuiJuiSU-patched-boot-*.img`。
把该文件用 `fastboot flash boot` 刷回重启，首页才会从「引擎未响应」
变成「工作中 (HUI)」。**刷前保留原厂 boot 备份**。

### 首次安装仍建议的路径

「修补并安装」需要当前 shell 已有 Root。首次从无 Root 换到内核级 Root，
请选「选择要修补的镜像」导出 `HuiJuiSU-patched-*.img`，**保留原厂 boot 备份**，
用 fastboot 刷回后重启。若当前 Root 来自 Magisk / KernelSU，直接覆盖 boot
会替换原方案，风险自负。

## 排错：修补成功但「导出失败：.../new-boot.img: open failed: EACCES」

真机日志末尾：
```
- 完成：SuperKey 已写入内核，KPM 能力已就绪
导出失败：/data/user/0/com.huijui.sunext.edition/files/kp/new-boot.img: open failed: EACCES (Permission denied)
```

### 定位：修补已经成功，错只在「导出」这一步

`Repack completed: new-boot.img`、`已生成修补镜像`、`完成：SuperKey 已写入内核`
三条都出现，说明解包 → KALLSYMS → 注入 → 重打包全部跑通，内核镜像本身没问题。
UI 先 `File.isFile` / `length()`（**stat，不检查权限位**）拿到大小并提示成功，
随后 `patched.copyTo(out)` 才真正 `open` 源文件读取，于是 EACCES。

### 根因

`kptools` 是 native ELF，`repack` 创建 `new-boot.img` 时可能给出不含读位的 mode
（进程通过已打开的 fd 写完即退出，自身不依赖文件权限）。文件属主虽是 App UID，
但 mode 无 `r` 时，App 再按路径 `open(O_RDONLY)` 会被 DAC 拒绝——
这也解释了「能 stat 到长度却打不开读」的割裂现象。
它和前两轮是两个独立问题：**W^X** 挡的是 execve kptools，
**Argument list too long** 炸的是 KALLSYMS 检查，这次挡的是读产物。

### 修复（双保险）

1. `boot_patch.sh` 在 `repack` 之后 `chmod 0644 new-boot.img 2>/dev/null || true`；
   顺带让脚本内 `flash_image` 的 `cat new-boot.img` 也能读到（刷写路径同样受益）。
2. `KernelPatchBootPatcher.patch()` 成功后再 `setReadable(true, false)`，
   并把产物复制到 App 自己创建的 `cacheDir/HuiJuiSU-patched-<target>.img`，
   `PatchResult.patched` 改为返回这份副本，导出统一从副本读。
   副本由 App 进程创建，权限确定，彻底绕开脚本工作目录里文件的权限不确定性；
   若复制仍失败则明确报「修补已完成但产物无法读取」，不再伪装成导出失败。
3. 安装页导出前 `out.parentFile?.mkdirs()`，失败文案补充「修补镜像本身已生成」。

验证说明：本仓库沙盒的文件系统忽略权限位（`chmod 000` 后 `st_mode`
仍为 `0777`），无法在本地精确复现 DAC 拒绝；但「`stat` 不检查 mode、
`open` 检查 mode」是 POSIX 标准语义，与真机日志「能显示大小却 open EACCES」
完全吻合。已做的本地检查：`sh -n` / `bash -n` 通过，Kotlin 改动点
大括号平衡，脚本与 Kotlin 均确认包含 `chmod 0644` / `cacheDir` 副本逻辑；
Kotlin 编译由两库 GitHub Actions 实际构建验证。

## 状态机修复：刷入修补内核后应显示「工作中」而不是「引擎未响应」

### 现象

真机同一台设备同时装了 FolkPatch 与 HuiJuiSU：

- FolkPatch 首页：`工作中 / 版本: 115404 / 内核补丁版本 0.13.9 / su /system/bin/su`
- HuiJuiSU 首页：`引擎未响应`（琥珀色）

用户预期「修补之后应该和 FolkPatch 一样有『工作中』字样」。

### 根因（两层，都不是刷机失败）

1. **流程层**：「选择要修补的镜像」只是**产出** `new-boot.img`，
   必须再用 `fastboot flash boot` 刷回并**重启**，KernelPatch 内核才真正跑起来。
   脚本跑完 ≠ 内核已激活。图里 FolkPatch 能显示「工作中」，是因为它修补的
   内核早就刷进去了。
2. **代码层（真正的缺陷）**：`RootEngineVerifier` / `RootStatusRepository`
   的状态机是旧 HUI LKM / helper 时代留下的，只认 `usedHuiHelper`。
   KernelPatch 走的是 **SuperCall 应用线程原地提权**，`usedHuiHelper=false`，
   于是 `huiRootVerified=false`；而 `RootManagerDetector` 又把
   `KernelPatchBackend.isReady()` 判成 `HUIJUI`，`classifyEngine` 落到
   `HUI_STALE` → 标题「引擎未响应」。
   **即使已经刷入自己修补的镜像并重启，旧版也会一直显示「引擎未响应」。**
   之前的 `KernelPatchBackend.isReady()` 只在管理器识别里用到，从未接进状态机。

### 修复（本轮）

| 文件 | 改动 |
| --- | --- |
| `RootEngineVerifier.kt` | `EngineStatus` 增加 `kernelPatchActive` / `kernelPatchVersion`；`checkStatus()` 末尾调用 `KernelPatchBackend.isReady()` + `kernelPatchVersion()` 带回 SuperCall 证据 |
| `RootStatusRepository.kt` | 新增 `HuiEngine.KERNEL_PATCH`，`classifyEngine` **优先**判定；SuperCall 通过时不再被 `id` 命令超时拖成「状态待确认」、也不落入 NotRooted；`describe` 输出「KernelPatch 内核在线 · 补丁 0.13.9 · SuperCall 认证通过 · 版本码 xxxxx · KPM 就绪」 |
| `RootMigrationPlan.kt` | `KERNEL_PATCH` 计入 `nativeCommandChannel` |
| `ToolboxScreen.kt` | 标题 `工作中 (KernelPatch)`、绿色；副标题直接展示版本详情；`HUI_STALE` 提示改为「未激活或 SuperKey 不匹配，填入刷入时用的同一 SuperKey 后点右上角刷新」 |
| `KernelPatchInstallScreen.kt` | SuperKey 输入**即时**安全保存（以前只有点「下一步」才存）；说明补「必须与已刷入内核的 SuperKey 一致」 |
| `HuiStrings.kt` | 新标题补繁体 / 英文映射 |

视觉仍是本软件深色玻璃 UI，只把状态文案与 FolkPatch 的「工作中」对齐，
不照搬浅色 Material 卡片。

### 为什么 SuperKey 很关键

所有 SuperCall 都必须用**刷进内核时烧入的那个 SuperKey** 认证，本项目
不提供任何默认密钥回退（FolkPatch 4.3~V5.0-KP-0.13.8 的硬编码 `"su"` 漏洞
正是这么来的）。因此：

- 刷入本应用修补的镜像 → 用修补时填的 SuperKey → 重启后显示「工作中 (KernelPatch)」
- 当前内核由 **APatch / FolkPatch** 修补 → 在「修补 / 安装」页填入**它们当时用的**
  同一个 SuperKey，回首页点右上角刷新，同样会显示「工作中 (KernelPatch)」
- 若那个管理器用的是默认 `"su"`，本应用的安全策略**拒绝保存该弱密钥**，
  只能用本应用重新修补并刷入自己的密钥
- 密钥不匹配时不会伪造「工作中」，而是给出可操作提示

版本码 `sc_kp_ver` 与 FolkPatch 首页「版本: 115404」同源；补丁版本
`0.13.9` 与 `kpimg` / `kp_version.h` 一致。

## 超级用户页「给不了权限」与「三个管理器共用一份 boot」

### 现象

「超级用户」页所有应用显示 `未核验`、开关灰色不可点，提示：
> 当前 HUI LKM 未实现应用授权接口；写入本地名单不会授予或撤销 Root

而同一台设备上 FolkPatch 显示「超级用户 6 / 系统模块 6」。

### 根因

`HuijuiDeviceBridge` 是旧 HUI LKM / Magisk 时代留下的授权适配层：
`supportsPolicyManagement()` 只认 Magisk 系列，走
`magisk --sqlite` 读写 `policies` 表；`RootManager.HUIJUI` 被明确归入
`Unsupported`，`unsupportedReason()` 直接写死「HUI LKM 未实现应用授权接口」。

于是 `readPolicyState()` 永远返回 `Unsupported` → `SuperUserScreen` 的
`policyKnown=false` → `Switch(enabled = policyKnown && enabled)` 被禁用。

**但项目里早就有 `KernelPatchBackend.grant/revoke/suUids`**
（对应 `sc_su_grant_uid` / `sc_su_revoke_uid` / `sc_su_allow_uids`），
也就是内核里那份全局 su allow list —— 只是从来没接进授权页。
截图那句提示是**过时文案**，不是能力缺失。

### 一份 boot 能不能给 APatch / FolkPatch / HuiJuiSU 三个共用？

**能，且这正是 KernelPatch 的设计。** 协议层三者的 JNI 都是同一套
`supercall.h`：syscall 45、魔数 `0x1158`、同样的命令码与版本码。

```
修补一次 boot  →  注入一份 kpimg + 烧入一个 SuperKey
                        │
        ┌───────────────┼───────────────┐
     APatch          FolkPatch      HuiJuiSU
        └────── 同一个 SuperKey ──────┘
                        │
        连的是同一个内核补丁、同一份 su allow list、同一份 KPM 列表
```

- **不需要**给三个管理器各修补一次，**也不能**同时刷三份 boot；
- 授权名单存在**内核**里，是全局的：本应用拨开关，APatch / FolkPatch
  打开看到的也是同一份（图二 FolkPatch 的「超级用户 6」就是这份名单）；
- 三个 App 可以同时安装并存，互不覆盖 boot。

### 成立条件（缺一个就认证失败）

| 条件 | 不满足的后果 |
| --- | --- |
| 修补镜像已 `fastboot flash boot` 并**重启** | 内核没换，SuperCall 无响应 |
| 三个 App 填**同一个 SuperKey** | `sc_ready` 返回 false，认证不通过 |
| App 内 `kp_version.h` 与 `kpimg` 版本码一致（0.13.9） | 内核拒绝 SuperCall |
| SuperKey 不是 `"su"` 等弱口令 | 本应用拒绝保存（FolkPatch 4.3~V5.0-KP-0.13.8 硬编码默认 `"su"` 的本地提权漏洞） |

⚠️ 若现有内核由老版 FolkPatch 用默认 `"su"` 修补，本应用**拒绝**该弱密钥，
只能用自定义 key 重新修补**一次**；之后三个 App 都填这个 key 即可共用。

### 本轮改动

| 文件 | 改动 |
| --- | --- |
| `HuijuiDeviceBridge.kt` | `kernelPatchPolicyAvailable()` = `KernelPatchBackend.isReady()`；`supportsPolicyManagement` 纳入 KernelPatch；`updatePolicy` 走 `grant/revoke` 并**回读内核名单**校验；`readPolicyState` 用 `suUids()` 映射包名返回 `Confirmed(manager, packages)`；删除过时的「HUI LKM 未实现」文案，改为「填入同一 SuperKey 即可共用同一份内核名单，无需重刷 boot」 |
| `RootPolicyState.kt` | `Confirmed` 详情说明「已从 KernelPatch 内核回读，与 APatch / FolkPatch 共用同一份名单」 |
| `KernelPatchInstallScreen.kt` | SuperKey 说明补「一份 boot 只烧一个 key，三个 App 共用，无需各刷一次」 |

`manager` 取本次 `RootManagerDetector.detect()` 的结果，与
`VerifiedPolicyStore` 的 `lease.manager` 对齐，避免快照被判成「授权后端已变化」。

### 验收

1. 装最新版 → 「修补 / 安装」填入**刷入 boot 时用的同一个 SuperKey**
2. 回首页刷新 → 显示「工作中 (KernelPatch)」
3. 进「超级用户」→ 提示变为「已从 KernelPatch 内核（SuperCall）回读授权名单…」，
   应用行显示「已授权 N」、开关可点
4. 拨动任一开关 → Toast 无报错、列表回读保持；打开 APatch / FolkPatch
   看到的授权数应与本应用一致

## 授权与 KPM：补齐内核级管理器的最后两块

用户反馈三件事：超级用户页「给不了权限」、不希望 APatch / FolkPatch / HuiJuiSU
共用一个修补后的 boot、以及「找不到刷写 KPM 的位置」。

### 1. 为什么「给不了权限」

超级用户页的开关状态来自 `RootPolicyState`，只有从后端**回读成功**
（`Confirmed`）才可拨动。以前的实现把可用性绑在
`RootManagerDetector.detect()` 的结果上，且 `HuijuiDeviceBridge` 里明确写着
「一份修补 boot 只烧一个 SuperKey，三个管理器共用同一份内核名单」。
于是：SuperCall 未认证（SuperKey 没对齐 / 内核没刷入）→ `Unsupported` →
全部「未核验」、开关灰掉，页面还会显示过时的「HUI LKM 未实现授权接口」文案。

**已改**：

| 文件 | 改动 |
| --- | --- |
| `HuijuiDeviceBridge.kt` | 授权读写与回读分支改为只看 `KernelPatchBackend.isReady()`，与设备里装了哪个管理器 App 解耦；删掉「共用」承诺 |
| `RootPolicyState.kt` | `detail` 按内核归属区分：专属内核 / 外部内核，不再写「与 APatch / FolkPatch 共用」 |
| `RootMigrationPlan.kt` | 「独立授权接口尚未实现」改为「SuperCall 授权接口已接入，写入并回读校验」 |
| `HuijuiDeviceBridge.unsupportedReason` | 不可用时给出可操作指引，并说明隔离与接管的区别 |

即：SuperCall 认证通过后，超级用户页会真正读写内核 `su allow list`
（`sc_su_grant_uid` / `sc_su_revoke_uid` / `sc_su_allow_uids`），
每次修改都回读校验，不再只是本地名单。

### 2. 「三个管理器不能共用一个修补后的 boot」

**先说物理事实**：一台设备同一时刻只有一个 boot 分区，只能刷一份镜像；
KernelPatch 内核里也只有一份 `kpimg`、一个 SuperKey、一份全局 su allow list。
所以「三个 App 各刷一份 boot」物理上做不到。能做到的是**密钥域隔离**——
这也是本次采用的方案。

#### 实现：`KernelPatchIdentity`（新建）

```
用户主密钥  ──SHA256(域名|主密钥)──▶  hj1.<24 hex>   （28 字符，专属派生密钥）
                                        │
                                        └── 写入 boot 内核的 -S 参数
```

- 修补 / 刷入时，`KernelPatchInstallScreen` 把**派生值**传给
  `boot_patch.sh -S`，不再是用户主密钥本身。
- APatch / FolkPatch 不知道这个派生值，即使用默认 `"su"` 或用户原始主密钥
  也过不了 SuperCall HELLO，因此**认证不了这份镜像、读不到它的 su allow list**。
- 本地 `SuperKeyVault` 仍只存用户主密钥；认证时
  `KernelPatchBackend.resolveKey()` 依次尝试 `derive(user)` → `user`：
  - 自己修补的镜像：派生值命中 → `isManagedKernel() = true`
  - 外部 APatch / FolkPatch 修补的内核（或早期版本产物）：派生失败、主密钥命中 →
    `isManagedKernel() = false`，首页 / 授权页 / KPM 页都会**明确标注「外部内核」**，
    不伪装成专属内核
- 派生值长度 28，落在 `SUPERCALL_KEY_MAX_LEN(0x40)` 与
  `SuperKeyVault.validate` 的 8..63 范围内，字符集仅 `[A-Za-z0-9_.-]`。

**零重刷**：已经刷入的旧版/外部镜像不受影响（主密钥回退仍可认证）；
只有**新修补**的镜像才带隔离。要彻底隔离，用本应用重新修补并刷入一次即可。
`sc_skey_set` 轮换在这种派生域下会破坏一致性，已改为引导走重新修补流程。

### 3. 刷写 KPM 的位置

后端 `KernelPatchBackend` 早就有 `loadKpm / unloadKpm / controlKpm / kpmList /
kpmInfo / kpmCount`，但**没有任何 UI 入口**。本轮补上：

| 入口 | 落点 |
| --- | --- |
| 首页快捷卡「KPM 管理」 | `AppRoutes.KPM` |
| 「修补 / 安装」页底部「打开 KPM 管理」按钮 | 同上 |
| 新页 `feature/kpm/KpmScreen.kt` | 深色玻璃 UI：`HuiFrostedScaffold + GlassCard + ZakoText` |

新页能力：选择本机 `.kpm` → 复制到应用私有目录 → `sc_kpm_load`（可填参数）；
刷新/查看已加载模块与 `kpmInfo`；卸载 `sc_kpm_unload`；对选中模块执行
`sc_kpm_control`。未认证 SuperCall 时按钮禁用并给一键跳转「修补 / 安装」。

KPM 是**内核补丁模块**，与「模块」tab 里的 Magisk/KSU 系统模块不是一回事，
所以单独建页、不放进模块 tab。

### 验收

- 重新下载 v1.0.0 最新包 → 填主密钥 → 修补 → fastboot 刷入 → 重启
- 首页显示「工作中 (KernelPatch)」且副标题含「本应用专属内核 · 密钥已隔离」
- 超级用户页开关可拨，授权后回读一致
- 首页「KPM 管理」可加载 / 卸载 / control `.kpm`
- 此时用 APatch / FolkPatch 打开同一台设备，SuperCall 认证不通过（密钥不同）

## 排错：超级用户页「KernelPatch 拒绝修改授权（rc=-1）」

### 先纠正一个误导

旧失败文案是：
```
KernelPatch 拒绝修改授权（rc=-1）。请确认 SuperKey 与刷入 boot 时用的完全一致
```
**这句是错的，别再去改 SuperKey。** 能走到 `sc_su_grant_uid` 说明
`KernelPatchBackend.isReady()` 为 true，也就是 `SUPERCALL_HELLO` 已经用当前
密钥认证通过并返回 `0x11581158`。密钥是对的，版本码也匹配
（`kp_version.h` = 0.13.9，与 FolkPatch 首页一致）。

### rc=-1 到底是什么

`-1` 就是内核的 **`-EPERM`**（Operation not permitted），不是密钥错、不是
参数错（那会是 `-EINVAL = -22`）。

KernelPatch 对 SuperCall 命令分两类：

| 类别 | 命令 | 调用者要求 |
| --- | --- | --- |
| 探测 / 读 | `HELLO` `KP_VER` `SU_NUMS` `SU_LIST` | 只要 SuperKey hash 匹配 |
| **写** | `SU_GRANT_UID` `SU_REVOKE_UID` `KPM_LOAD` `KPM_UNLOAD` `KPM_CONTROL` | **调用线程自身必须是 root（uid 0）** |

`RootExec.ensureRoot()` 确实会调 `sc_su` 提权，但那发生在**另一个 IO 线程**；
Linux 的 cred 是 **per-thread** 的，超级用户页拨开关所在的线程从来没被提权，
于是内核回 `-EPERM`。这也解释了为什么「读白名单」能成功（列表能列出来）、
「拨开关写白名单」却失败。APatch 官方 JNI 在 grant/revoke 之前同样先切 root，
本项目初版漏了这一环。

### 已修（本轮）

| 文件 | 改动 |
| --- | --- |
| `KernelPatchBackend.kt` | 新增 `escalateForWrite(key)`：先用 `sc_su` 把**当前线程**切成 uid 0，scontext 依次试 `u:r:magisk:s0` / `u:r:kp:s0` / `u:r:kernel:s0`；`grant` / `revoke` / `loadKpm` / `unloadKpm` / `controlKpm` / `suUids` 全部先提权再发命令；`escalateInProcess()` 复用同一逻辑 |
| `KernelPatchBackend.diagnostic()` | 输出「专属/外部内核 · 版本码 · 提权 rc · 白名单项数」，失败时随错误一起展示，便于定位 |
| `HuijuiDeviceBridge.kt` | 删掉误导的「确认 SuperKey」文案；按 `rc` 解释 `-EPERM` / `-EINVAL`；区分专属内核与外部内核给出不同指引；`fail()` 截断从 240 放宽到 600，避免诊断被截掉 |
| `SuperUserScreen.kt` | 授权未核验时增加「去修补 / 安装」直达按钮，不用回首页找入口 |
| `MainActivity.kt` | 传入该跳转 |

### 还有一个前提没变

你这台设备的内核是 **FolkPatch 修补的**（首页「工作中 / 补丁 0.13.9」），
HuiJuiSU 目前是**接管模式（外部内核）**：SuperCall 认证通过、能读名单，
但内核是否允许外部 App 切 cred 写白名单，取决于那个内核的实现。
补上原地提权后多数情况能写成功；**若仍报 -EPERM，正确做法不是改密钥，
而是用本应用「选择要修补的镜像」重新修补并 fastboot 刷入、重启**——
这既解决授权写入，也正好得到上一轮要的「专属派生密钥隔离内核」，
APatch / FolkPatch 无法认证这份镜像。

### 验收

重新下载 v1.0.0 最新包 → 超级用户页拨任意开关：

- 成功：显示「已授权 1」，重新核验后保持一致
- 仍失败：错误里应出现 `通道：外部修补内核 · 版本 xxxxx · 提权 rc=-1 · 白名单 6 项`
  之类的诊断，并且有「去修补 / 安装」按钮；按提示重新修补刷入即可

刷机前务必保留原厂 boot 备份。

## 双模式：Root 管理器 / 辅助器

### 诉求

「把软件改为真正的 Root 管理器、辅助器」。确认口径后按**管理器＋辅助器双模式**实现，
且**外部内核下全部能力开放但全程标注**。

### 为什么必须分形态

一台设备同一时刻只有一个 boot 分区、一个 KernelPatch 内核、一份 SuperKey。
所以「本应用是不是真正的 Root 管理器」不取决于装了哪个 App，而取决于
**当前跑的是谁修补的内核**。这个事实此前散落在 `resolveKey()` 的回退逻辑里，
UI 只会含糊说「外部内核」，用户分不清自己是管理器还是借了别人的内核。

本轮把形态提为一等状态 `KernelPatchMode`（新建）：

| 形态 | 判定 | 身份 | 能力 |
| --- | --- | --- | --- |
| `MANAGER` | `resolveKey()` 命中 `hj1.*` 派生值 | 真正的 **Root 管理器** | Root / 应用授权 / KPM 全部由本应用自己的内核提供；APatch / FolkPatch 认证不过这份镜像 |
| `COMPANION` | 派生失败、主密钥回退命中 | **辅助器** | 全部能力开放（读写 su allow list、加载/卸载/control KPM），但来自外部内核、名单与 APatch / FolkPatch 同域、可能受其限制 |
| `OFFLINE` | SuperCall 未认证 | 未认证 | 内核能力不可用，引导修补刷入 |

判定唯一入口 `KernelPatchBackend.currentMode()`，**与设备上装了哪个管理器 App 无关**。

### 链路改动

| 文件 | 改动 |
| --- | --- |
| `KernelPatchMode.kt`（新） | 枚举 `MANAGER / COMPANION / OFFLINE`，带 `label` / `short` / `banner` 三档文案 |
| `KernelPatchBackend.kt` | `currentMode()`；`isManagedKernel()` 委托给 `isManager`；`diagnostic()` 输出形态标签 |
| `KernelPatchIdentity.kt` | `modeOf(key)` + `describe()` 统一取形态短标签 |
| `RootEngineVerifier.kt` | `EngineStatus` 带 `kernelPatchMode`，`checkStatus()` 回填 |
| `RootStatusRepository.kt` | `HuiEngine` 新增 `KERNEL_PATCH_COMPANION`；`classifyEngine` 按形态分流；`describe` 两形态各自身份与同域提示 |
| `RootMigrationPlan.kt` | 原生通道覆盖辅助器；检查报告按形态措辞 |
| `RootPolicyState.kt` | 授权详情按管理器 / 辅助器标注，辅助器明确「全部能力已开放但同域」 |
| `HuijuiDeviceBridge.kt` | 失败提示与 `unsupportedReason` 统一到「管理器 / 辅助器」措辞 |
| `HomeReadiness.kt` | 首页引导卡按形态分流：`Root 管理器已就绪`（跳 KPM）/ `辅助器模式 · 全部能力已开放`（跳重新修补）；`policyLabel` 带形态前缀；新增 `HomeNextStep.KPM` |
| `ToolboxScreen.kt` | 状态卡标题 `工作中 · Root 管理器` / `工作中 · 辅助器`；色分绿 / 青；辅助器副标题给出「重新修补刷入成为独立管理器」路径 |
| `KpmScreen.kt` | 内核通道卡显示形态标签 + `banner`，COMPANION 用青色；按钮**不禁用**（全部能力开放） |
| `SuperUserScreen.kt` | 头部显示 `${label} · ${short}` 身份行 |
| `KernelPatchInstallScreen.kt` | 顶部「当前运行形态」卡，按三形态给出成为独立管理器的明确路径 |
| `HuiStrings.kt` | 新标题 / 身份词补繁中、英文映射 |

### 关键：不偷偷降级、也不偷偷升级

- 辅助器形态下**不禁用任何能力**（用户要求），但首页、超级用户页、KPM 页、安装页
  都会写明「辅助器 / 外部内核 / 名单同域 / 受该内核限制」，绝不伪装成专属内核。
- 管理器形态下明确写出「专属密钥已隔离、APatch / FolkPatch 无法认证」。
- 从辅助器升级为管理器的路径唯一且明确：
  **「修补 / 安装」→ 选择要修补的镜像 → 导出 → `fastboot flash boot` → 重启**。
  重启后 `resolveKey()` 命中 `hj1.*`，状态自动变为 `MANAGER`，无需用户手动切换开关。

### 不变的部分

上游仍是 `bmax121/APatch`（不是 KernelSU 下游）；`kpimg` / `boot_patch.sh` /
SuperCall 协议 / 自签密钥 / debug+release 双包 / v1.0.0 资产全部不动。
这一轮是**身份与标注层**改造，不重刷内核、不影响已刷入的镜像。

## 从辅助器升级为「独立生效的 Root 管理器」

### 物理边界（必须先说清）

App 改代码**不能凭空让内核变成自己的**。一台设备只有一个 boot 分区、
一个 KernelPatch 内核、一份 SuperKey。独立生效的唯一条件是：

> 带本应用专属密钥的修补镜像真的写进 boot 分区，并且重启后
> `resolveKey()` 命中 `hj1.*` 派生值（`KernelPatchMode.MANAGER`）。

所以这一轮做的不是改状态机文案，而是把原来需要
**导出 → 电脑 fastboot → 刷入 → 重启** 的四步，做成 App 内一键闭环，
并在重启后用真实内核身份验收，绝不靠缓存伪装成功。

### 为什么辅助器必须保留全部能力

升级流程要「借当前外部内核给的 Root」去写 boot 分区：

```
RootExec.ensureRoot()
  → KernelPatchBackend.escalateInProcess()（当前是外部内核，主密钥回退命中）
  → root shell 能 dd 写 /dev/block/by-name/boot*
```

如果按早先设想把外部内核下的能力禁掉，这条升级路径就断了。
上一轮「双模式 / 外部内核全部能力开放但全程标注」是这一轮的前提。

### 一键流程（IndependentInstaller.install）

| 步 | 动作 | 防呆 |
| --- | --- | --- |
| 0 | 校验 SuperKey、确认当前有 Root | 无 Root 时明确告知：App 写不了 boot，必须走 fastboot 路径 |
| 1 | `resolveBootTarget()` 定位 boot / init_boot 块设备 | 定位不到直接停 |
| 2 | 脚本 `dd` 备份原厂镜像为 `stock-backup.img` | 备份失败 / 为空 → **abort，绝不刷写** |
| 3 | 注入 `hj1.*` 专属派生密钥 + `kpimg`，`dd` 写回分区 | `flash_image` 内有 `blockdev --setrw` / 尺寸检查 / `conv=notrunc,fsync` |
| 4 | 写后校验：比对分区头部 4KB 与产物摘要（`md5sum`，回退 `cksum`） | 不一致 → **abort 并要求立即恢复备份**，不假装成功 |
| 5 | `WRITE_VERIFIED=1` + `STOCK_BACKUP=` 回传给 Kotlin | Kotlin 双保险：无该标记即判失败 |
| 6 | 备份导出到 `Download/HuiJuiSU/`、落 `pending` 标记 | 用户随时能救砖 |
| 7 | 引导重启（**不自动重启**，UI 二次确认） | 避免误触 |
| 8 | 下次进程启动 `reconcileOnBoot()` 读真实身份 | 见下 |

### 重启后验收（IndependentInstaller.reconcileOnBoot）

`HuiApp.onCreate` 里先 `SuperKeyVault.attach(this)`（否则反射兜底被隐藏 API
策略拦截会把 MANAGER 误判成 OFFLINE），再异步读 `pending`：

| 重启后真实形态 | 判定 | UI |
| --- | --- | --- |
| `MANAGER`（命中 `hj1.*`） | **独立化成功** | 绿色 ✔ 「APatch / FolkPatch 无法接管」 |
| `COMPANION`（仍命中主密钥） | 未生效 | 琥珀 ✘ 说明可能未真正重启 / 刷错分区 / AVB 回滚，提示用备份恢复后重试 |
| `OFFLINE` | 新内核未起来 | 琥珀 ✘ 提示恢复 boot |

**只有第一行才算独立生效。** 判定依据是 `KernelPatchBackend.currentMode()`，
与用户"我以为刷好了"无关。

### 代码改动

| 文件 | 改动 |
| --- | --- |
| `IndependentInstaller.kt`（新） | `install()` 主流程、`reconcileOnBoot()` 验收、`reboot()`、备份导出、`IndependentState` 状态流 |
| `boot_patch.sh` | flash 分支新增刷前备份、`hash_head()` 写后摘要校验、`STOCK_BACKUP=` / `WRITE_VERIFIED=1` 标记 |
| `KernelPatchBootPatcher.kt` | `PatchResult` 增 `backup` / `writeVerified`；`flash()` 解析校验标记、复制备份到 cacheDir；备份纳入清理清单 |
| `HuiApp.kt` | onCreate 挂载 SuperKeyVault + 异步调用 `reconcileOnBoot` |
| `KernelPatchInstallScreen.kt` | 「一键成为独立 Root 管理器」卡：执行、日志、成功/失败结果、二次确认重启、无 Root 提示 |
| `HomeReadiness.kt` / `ToolboxScreen.kt` | 辅助器引导与副标题改指向一键独立化，不再让用户去找 fastboot |

### 不变的部分

上游仍是 `bmax121/APatch`；`kpimg` / `kptools` 仍由 CI 从 KernelPatch 0.13.9
官方 Release 拉取；JNI SuperCall、专属派生密钥、双模式、自签密钥、
debug+release 双包、v1.0.0 资产全部不动。这一轮是**落地闭环**，
不重编内核补丁、不改变密钥隔离算法。

### 验收步骤（真机）

1. 装最新 v1.0.0 包（debug / release 签名不同，不能互盖）
2. 当前 FolkPatch 内核 → 首页显示「工作中 · 辅助器」，引导卡按钮为「一键成为独立管理器」
3. 进「安装」页 → 填 SuperKey → 点「开始独立化」
   日志应依次出现：目标分区 / 刷前备份 / 写后校验通过 / `STOCK_BACKUP=` / 原厂 boot 已备份 / ✔ 已写入并通过校验
4. 确认 `Download/HuiJuiSU/` 里能取到原厂备份 → 点「立即重启」→「确认重启」
5. 重启后打开 App：首页应变为绿色 **「工作中 · Root 管理器」**，安装页显示 ✔ 独立化成功
6. 再用 APatch / FolkPatch 打开，SuperCall 认证不通过（读不到这份内核的名单）
7. 拨授权开关写入并回读一致、加载一个 `.kpm` 成功

⚠️ 若第 5 步仍是「辅助器」，说明刷写未生效（AVB 回滚 / 刷错分区 / 未真正重启），
按提示用原厂备份恢复，不要反复刷。刷机前务必确认备份可取。
本项目此前所有修补日志只证明**镜像生成成功**，不证明重启后内核在线；
这一轮的重启验收就是为了补上这个缺口。

## 隐藏与清理 + 修补页对齐 + 身份措辞收敛

### 三项确认口径

1. 隐藏效果：**隐藏名单 + 痕迹清理（App 层）**，不承诺内核级隐藏
2. 修补页：**完全对齐 APatch / FolkPatch 截图**（纯选项页，没有别的东西）
3. 辅助器：**保留但不强调**；首页 / 安装页不再出现「辅助器」字样，统一按
   「安装 / 修补」引导；外部内核只在诊断类页面标注

### 一、隐藏名单 + 痕迹清理（比 APatch / FolkPatch 覆盖更广）

新增 `feature/hide/HideScreen.kt`，首页快捷卡「隐藏与清理」与工具页入口都可进入。
复用 `AppRoutes.HIDING`（此前只是 `BuiltinCoreScreen` 占位）。

| 新增 | 作用 |
| --- | --- |
| `HideConfig.kt` | 隐藏名单、11 项开关的 SharedPreferences 持久化，默认全开 |
| `RootTraceCleaner.kt` | 读 assets 脚本、注入开关与名单、写 filesDir 后经 RootExec 执行，逐行回传日志 |
| `assets/hide/clean.sh` | 11 类检测点收敛脚本，**全部 mv 备份 + manifest，绝不 rm** |
| `assets/hide/restore.sh` | 按 manifest 原样恢复，含 `pm unhide` 解除图标隐藏 |

11 类检测点：`su` 路径收敛、管理器包名核查、KernelPatch 残留、KPM 残留、
修补产物、其它 root 方案残留、`/proc/mounts` 特征、`getprop` 特征、日志与 ANR、
隐藏名单内应用的检测缓存、本应用桌面图标（`pm hide`）。

比 APatch / FolkPatch 更好的点（都在 App 层可兑现的范围内）：

- **维度更全**：从「su + 包名」扩到 11 类，含 KPM / 修补产物 / 挂载与属性特征
- **全部可逆**：任何被收敛项都写 manifest，一键恢复原样，包括桌面图标
- **隐藏名单下发**：写到 `/data/local/tmp/huijui_hide_targets`，供后续可选的
  内核隐藏 KPM 消费，形成 App 层 → 内核层扩展点
- **逐项开关 + 逐行日志**，失败项明确列出，不假装成功

⚠️ **边界（页面顶部原样展示，不夸大）**：kpimg 是上游 KernelPatch 预编译二进制，
`syscall 45`、内核 KPM hook、`/data/adb/apd` 都在内核态，App 层清理改不了内核特征。
要内核级隐藏必须按设备内核版本编译隐藏 KPM 并逐台真机验收。

### 二、修补页严格两阶段（对齐截图）

`KernelPatchInstallScreen` 新增 `InstallStage { SELECT, EXECUTE }`：

- **SELECT**（首屏）：只有 4 个单选项 + 「选择一个启动来恢复到引导分区」折叠组
  + 底部「下一步」。形态卡、一键独立化卡、SuperKey、KPM 卡、执行日志、未 Root
  提示**全部从首屏移除** —— 视觉与截图一致，没有别的东西。
- **EXECUTE**（点「下一步」后）：出现「已选方式 / 内核状态 / 返回重新选择」卡，
  以及一键独立化、SuperKey 输入、执行日志。底部按钮由「下一步」变「开始执行」。

能力一项没删：KPM 入口在首页快捷卡；一键独立化与修补执行都在 EXECUTE 页；
`runNext()` 的 5 个分支原样保留。

### 三、身份措辞收敛（保留双模式，不强调）

`KernelPatchMode` 新增 `publicLabel` / `publicBanner`：

| 位置 | 改动 |
| --- | --- |
| 首页状态卡 | 「工作中 · 辅助器」→ 「工作中 (KernelPatch)」（青色保留作视觉区分） |
| 首页副标题 / 引导卡 | 改为「按安装 / 修补引导」「可独立安装」，按钮「去修补 / 安装」 |
| 首页 policyLabel | 「辅助器 · 」→「内核 · 」 |
| KPM 页 / 超级用户页 / 安装执行页 | `label` → `publicLabel`，banner → `publicBanner` |
| `RootStatusRepository.describe` | 用 `publicLabel`，同域提示改成「可在安装页刷入专属内核」 |
| 诊断类页面 | `HuijuiDeviceBridge` / `RootMigrationPlan` / `diagnostic()` **保留**「辅助器」精确标注 |

`label` / `banner` 字段不删，诊断与失败排错仍能看到准确身份。

### 不变

上游仍是 `bmax121/APatch`；`kpimg` / `kptools` 仍由 CI 从 KernelPatch 0.13.9
拉取；JNI SuperCall、专属派生密钥、一键独立化闭环、双模式、自签密钥、
debug+release 双包、v1.0.0 资产全部不动。

## 内核级隐藏（比 APatch / FolkPatch 默认更强）+ 功能全量对齐

### 诉求

「APatch 和 FolkPatch 有的功能我的也要有，隐藏效果更好；修补页只有选项、
没有别的东西；能像它们一样独立让用户取得 Root。」

上一轮已完成：修补页两阶段（SELECT 纯选项 / EXECUTE 执行）、一键独立化闭环、
身份措辞收敛。本轮补齐**隐藏的硬能力**与首屏的最后一点杂项。

### 功能对照（APatch / FolkPatch → 本应用）

| 能力 | APatch / FolkPatch | 本应用 |
| --- | --- | --- |
| 修补 boot / init_boot 取内核级 Root | ✅ | ✅（另有 App 内一键独立化，不需要电脑 fastboot） |
| 超级用户授权（读写 su allow list） | ✅ | ✅（写命令前原地提权，写入后回读校验） |
| KPM 加载 / 卸载 / control | ✅ | ✅（首页快捷卡 + 安装页入口） |
| 系统模块（APM / 类 Magisk 模块） | ✅ | ✅ |
| 隐藏应用 / 排除名单 | 用户态为主 | ✅ **App 层 11 类可逆收敛 + 内核层 3 项 SuperCall 直写** |
| 独立获取 Root | 导出后 fastboot | ✅ 一键刷入 + 写后校验 + 重启自动验收 |
| 隐藏桌面图标 / 痕迹清理 | 部分 | ✅ 全部 mv 备份、绝不 rm、一键恢复 |

### 隐藏升级：从「只清用户态」到「直写内核」

新增 `KernelHideManager`，三项都是 KernelPatch 原生 SuperCall 能力，
按官方 `bmax121/KernelPatch` 的 `user/supercall.h` ABI 实现，
并与内核 `call_kstorage_*` 参数对齐：

1. **排除名单直写内核**（`SUPERCALL_KSTORAGE_WRITE` / `KSTORAGE_EXCLUDE_LIST_GROUP=1`）
   隐藏名单里的包名解析成 uid，逐个写入内核排除名单，**写入后逐个回读校验**；
   名单中已移除的 uid 同步从内核清掉。不再是只往 `/data/local/tmp` 下发个文本文件。
   官方 `sc_kstorage_remove` 漏传 `did`（只传了 gid），这里按内核实现补齐。
2. **su 路径随机化**（`SUPERCALL_SU_RESET_PATH`）
   把上游固定的 `/system/bin/kp` 换成本次生成的 `/system/bin/.hj_<随机值>`，
   躲开"查固定路径"的检测；原路径持久化，**一键还原**。JNI 侧限制路径前缀与字符集。
3. **收紧全放行 scontext**（`SUPERCALL_SU_SET_ALLOW_SCTX`）
   清空内核里"仅凭 SELinux 上下文即可绕过 su 名单"的口子，缩小检测面与本地提权面；
   原值持久化，**一键还原**。

链路：`supercall.h`（C 封装）→ `huijui_kp_bridge.cpp`（JNI，新增 7 个 native）
→ `KernelPatchNatives` → `KernelPatchBackend`（写前 `escalateForWrite`）
→ `KernelHideManager` → `HideScreen` 新卡片（状态 / 三开关 / 应用 / 还原）。

⚠️ **边界原样保留**：syscall 45、kpimg 本身、KPM hook 都在内核态，
App 改不了；要抹掉内核特征仍需按设备内核版本加载隐藏 KPM 并逐台真机验收。
UI 与执行日志都不把 App 层吹成内核特征级隐藏。

### 修补页最后一点杂项

`InstallGroup` 增加 `plain` 模式：SELECT 阶段隐藏分组副标题、每个选项的说明行、
顶部 `KERNELPATCH · BOOT / INIT_BOOT` 副标题。首屏现在只有：
标题「安装」+ 返回、4 个单选项、折叠的「选择一个启动来恢复到引导分区」、
底部「下一步」。密钥输入、执行日志、一键独立化结果、重启验收全部收进
点「下一步」后的 EXECUTE 页，视觉仍是本软件深色玻璃体系。

### 身份措辞再收敛

- `HuijuiDeviceBridge` / `IndependentInstaller` 的用户可见失败文案去掉「辅助器模式」
- 超级用户页、安装执行页状态行不再拼接 `short` 里的「外部内核 · 待独立」
- 精确身份只留在诊断 / 排错（`diagnostic()`、`RootMigrationPlan`、执行日志）

### 不变

上游 `bmax121/APatch`（非 KernelSU 下游）；`kpimg` / `kptools` 仍由 CI 从
KernelPatch 0.13.9 官方 Release 拉取；专属派生密钥 `hj1.*`、一键独立化、
双模式、自签密钥、debug+release 双包、v1.0.0 资产全部不动。
