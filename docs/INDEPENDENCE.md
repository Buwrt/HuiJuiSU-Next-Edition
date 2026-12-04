# 真正独立的内核级 Root 管理器：定义、现状与路线

> 目标：**用户用本应用修补 boot → 刷入手机 → 重启后直接提取到 root，
> 整条链不再依赖 Magisk / APatch / FolkPatch 提供内核或授权。**

## 零、先说清「面具」指的是什么

- 如果指的是 **Magisk（面具）**：它改的是 ramdisk / init，属于 systemless 方案，
  **本来就不是内核级**，也不会注册 SuperCall。用本应用修补 boot 会替换掉它，
  风险自负（见 `docs/KP_INSTALL_ENTRY.md`）。
- 如果指的是**本应用现在像「戴着别人的外壳」**：这个感觉是对的，见下面 L2 ——
  `/system/bin/su` 与 APM 模块确实还跑在 APatch 的 `libapd.so` 上。
- 如果指首页一直显示「外部内核 · 辅助器」：那是 `COMPANION` 形态，
  因为当前 boot 是 APatch / FolkPatch 刷的，不是本应用刷的。

## 一、三级独立性

| 级别 | 含义 | 达成标准 | 当前 |
| --- | --- | --- | --- |
| **L1 运行独立** | 内核与 Root 由本应用自己提供 | 刷入本应用修补的 boot，重启后 `resolveKey()` 命中 `hj1.*` → `MANAGER`；SuperCall 在线；`id` 实测 uid=0；内核 su 名单可读 | ✅ **代码已具备**，待真机验收 |
| **L2 系统层独立** | 第三方 App 的 `su`、APM 系统模块由自有守护进程提供 | 自编译 apd / su broker，落盘到本应用专属路径，不再与 `/data/adb/apd` 共享 | ❌ 用 APatch 官方 `libapd.so` |
| **L3 内核实现自主** | kpimg（SuperCall、KPM hook）由本仓库自研编译 | fork `bmax121/KernelPatch` 内核源码，自行编译并做 KMI 适配 | ❌ 用 KernelPatch `0.13.9` 预编译二进制 |

**关键结论**：你描述的「修补完刷入手机、能提取到 root、真正独立」= **L1**，
现有内核通道已经能做到，不需要重写内核。你现在感觉不独立，来自两件事：
① 没做过真机刷入验收（文档自述 `device_verified=false`），所以从没见过 `MANAGER`；
② **L2 确实不是独立的** —— 这是下面要如实承认并给出路线的部分。

> 注意：「内核实现来自上游」≠「运行不独立」。Magisk / KernelSU / APatch 用户
> 也都不是自己重写 Linux 内核。独占 boot + 独占 SuperKey + 独占 su allow list
> 就是运行意义上的独立管理器。

## 二、L1 端到端流程（用户修补 → 刷入 → 提取 root）

### 前置（物理限制，任何内核级 Root 方案都一样）

1. **bootloader 可解锁**；`FlashGuard` 会读 `ro.boot.flash.locked`、
   `ro.boot.verifiedbootstate`、`ro.boot.vbmeta.device_state` 做刷写前检查。
2. 取得与**当前固件完全一致**的原厂 `boot.img`（GKI Android 13+ 通常是 `boot`；
   少数非标准布局才用 `init_boot`，脚本会校验解出的镜像是否真含 kernel）。
3. 准备一台电脑 + `fastboot`；若设备已有其它 Root，也可走 App 内「一键独立化」，
   但那是**借 Root 写 boot**，首次冷启动没有这条路。
4. 若 AVB 校验开启，需按设备实际情况处理 `vbmeta` 验证，否则新内核会被回滚或无法启动。

### 步骤

```
1  App「修补 / 安装」→「选择要修补的镜像」（修补本身不需要 Root）
2  填入 >=8 位、非弱、仅 [A-Za-z0-9_.-] 的 SuperKey
   —— 写入内核的是 hj1.* 派生值，务必离线备份这枚主密钥：
      清除 App 数据会丢 AndroidKeyStore 里的密文，内核还在却认证不了
3  导出 Download/HuiJuiSU/HuiJuiSU-patched-boot-*.img，保留原厂镜像备份
4  fastboot flash boot patched-boot.img   （或 fastboot flash init_boot）
5  重启 → HuiApp.onCreate 触发 IndependentInstaller.reconcileOnBoot()
6  App 启动 IndependentRootVerifier.verify() 取证：
     MANAGER / 版本码 / id 的 uid=0 / su 名单 / su 路径 / 系统补丁摘要
7  首页显示「内核级 Root 管理器」；APatch / FolkPatch 再打开应认证失败
```

### 验收口径（写类检查需手动，验证器只读）

- `id` 的 uid 为 0；`sc_ready` / `SUPERCALL_HELLO` 回显正确，内核补丁版本 = 0.13.9。
- 对某应用授权 / 撤销，内核 su allow list **写入后回读一致**。
- 加载 / 卸载一个 KPM，验证 `0x1020` 命令族。
- 重启后仍在线、专属派生密钥仍可认证，原厂备份可回滚。
- 记录设备型号、内核版本、kpimg 版本、证书指纹，更新 `docs/VALIDATION.md`。

## 三、L2 为什么现在不独立（必须承认）

`docs/SYSTEM_PATCH.md` 已写明：

- `libapd.so` 是 CI 从 `bmax121/APatch` 官方 Release APK **抠出来的**，本仓库不编译；
- 它提供 `/system/bin/su` 兼容入口、APM 系统模块、`magiskpolicy` / `resetprop` / `busybox`；
- `/data/adb/apd` 与 `/data/adb/ap/` 是**设备级共享路径**，二进制内部路径硬编码，
  APatch / FolkPatch / 本应用点「安装」会互相覆盖，**做不到**像内核那样靠 `hj1.*` 隔离；
- CI 全部候选 tag 取不到时状态为 `UNAVAILABLE`，系统补丁直接不可用。

也就是说：内核已经是你的，但第三方 App 敲 `su` 时走的是上游守护进程。

### 达到 L2 的路线（按成本排序）

| 方案 | 做什么 | 成本 / 风险 |
| --- | --- | --- |
| A. 自编译 apd 并改路径 | fork APatch 的 `apd`（Rust/NDK），把硬编码 `/data/adb/ap/` 改为本应用专属目录，随 APK 以自有产物分发 | 中：需要 NDK/Rust 工具链、真机调试；GPL 合规需保留声明 |
| B. 自有 su broker | 写一个薄 native 层，收到 su 请求后先查**内核 su allow list** 再经 SuperCall 提权并 exec | 高：**安全红线** —— 绝不能让任意本地进程裸提权。 FolkPatch 4.3~V5.0 的漏洞就是硬编码默认 `"su"` 让任意进程 `supercall(45,"su",...)` 提权。必须强制密钥 + 名单校验 + 真机渗透测试 |
| C. 维持现状并如实标注 | 保留上游 apd，UI/文档明确「系统补丁共享」 | 低：L1 不受影响，但 L2 永不达成 |

**本轮不实现 A/B**：沙箱没有 Android NDK / Rust 工具链，也无法做真机安全验证；
仓促落一个 su 入口会直接制造本地提权漏洞。`IndependentRootVerifier` 里
`SYSTEM_LAYER_OWNED` / `KERNEL_IMPLEMENTATION_OWNED` 两个开关保持 `false`，
达成条件全部满足后再改，并有单测锁定「不许偷偷打开」。

### 达到 L3 需要什么

fork `bmax121/KernelPatch`，自行编译 `kpimg` / `kptools`，处理各 KMI 适配、
`CONFIG_KALLSYMS` 依赖、SuperCall 版本码与 `cpp/kp_version.h` 同步、
内核 inline-hook 稳定性与真机砖机风险。这是另一个量级的内核工程，
**不影响 L1 目标**，可长期演进。

## 四、本轮代码改造

| 文件 | 作用 |
| --- | --- |
| `IndependentRootVerifier.kt`（新） | 以真实证据判定 L1，分级列出 L2/L3 缺口；纯函数 `classify()` 可单测 |
| `IndependentRootVerifierTest.kt`（新） | 8 个 JVM 单测，锁定「外部内核不算独立」「装了上游 apd 不算 L2」 |
| `RootManagerDetector.kt` | 原先 `isReady()` 就把 COMPANION 认成 `HUIJUI`，改为只有 `MANAGER` 才是本管理器 |
| `IndependentInstaller.kt` | 重启验收成功后附带独立性结论（UI 已有 SUCCESS 卡片，无需改 Compose） |
| `docs/INDEPENDENCE.md`（本文件） | 定义、流程、路线、安全红线 |
| `docs/ROOT_MANAGER_STATUS.md` | 追加独立性分级指引 |

**没有改动**：`build.yml`（CI 仍从上游拉二进制，改动需配套自编译产物）、
任何 `su` 可执行体、任何内核二进制、任何分区写入逻辑。

## 五、仍然做不到的事

- **App 自举**：锁定 BL / 无 Root 时，App 无法写 `boot` 分区（bootloader / AVB / SELinux）。
  首次安装必须 `fastboot` 或已存在的 Root。Magisk / KernelSU / APatch 同样如此。
- **与其它管理器并存**：一个 boot 分区、一份 kpimg、一个 SuperKey、一份全局 su 名单，
  物理上不能共存。`hj1.*` 做的是密钥域隔离，不是多内核共存。
- **沙箱内编译 / 真机验收**：本轮改动只做静态审阅 + JVM 逻辑单测，
  需你本机 `./gradlew :app:testDebugUnitTest :app:assembleDebug` 并按上文刷机验收。
