# 内核级 Root 管理器状态说明

> 本文是本项目 Root 身份的权威说明。与 `README.md` 旧版本或历史 HUI LKM
> 元数据冲突时，以本文与运行时 `KernelPatchBackend.currentMode()` 为准。

## 结论

**本项目是内核级 Root 管理器**（KernelPatch / APatch 血统），不是 Root 状态检查工具箱，
也不是 KernelSU 系下游。2026-12-03 的迁移（见 `ROOT_KERNEL_MIGRATION.md`）已把 Root
提供者从历史 HUI LKM 切换为注入内核镜像的 `kpimg`。迁移后代码链路完整，但部分文档与
UI 文案仍停留在迁移前，本轮已统一修正。

## 三层架构

| 层 | 位置 | 职责 |
| --- | --- | --- |
| 内核态 | `kpimg`（上游 KernelPatch 预编译二进制，注入 `boot` 内核镜像） | 提供 `SuperCall(syscall 45)`、`SUPERCALL_SU` 原地提权、内核 su allow list、KPM hook、内核级隐藏 |
| 通道层 | `core/root/uapi/supercall.h` → `app/src/main/cpp/huijui_kp_bridge.cpp`（JNI）→ `KernelPatchNatives.kt` | 命令码封装，SuperKey 认证，不伪造任何内核结果 |
| 管理器层 | `KernelPatchBackend` / `HuijuiDeviceBridge` / `SuperUserRepository` / `KernelPatchBootPatcher` / 各功能页 | 身份判定、授权与回读校验、KPM 管理、boot 修补与安装验收 |

`RootExec.ensureRoot()` 通过 SuperCall 把当前线程原地切为 root 凭据，随后 `sh` 子进程
继承；写类命令（授权、KPM 加载、隐藏设置）统一先提权，避免内核返回 `-EPERM`。

## 能力清单

- **超级用户授权**：`SU_GRANT_UID` / `SU_REVOKE_UID` / `SU_NUMS` / `SU_LIST` 直写内核名单，每次修改后回读校验，UI 只展示后端确认过的快照。
- **内核补丁模块**：KPM 加载 / 卸载 / control / 列表 / 详情（`0x1020~0x1032` 命令族）。
- **内核级隐藏**：排除名单、`su` 路径随机化、收紧全放行 scontext，均为 SuperCall 直写。
- **启动镜像修补**：`kptools` 解包 → 校验 `CONFIG_KALLSYMS` → 注入 `kpimg`（写入派生 SuperKey）→ 重打包 → 刷回 → 重启后身份验收；支持刷前备份与写后回读校验。
- **专属密钥域隔离**：本应用修补时写入内核的是 `hj1.` 前缀的派生密钥，APatch / FolkPatch 无法认证这份镜像、读不到这份 su 名单。

## 三种运行形态

| 形态 | 判定 | 是否完整的内核级 Root 管理器 |
| --- | --- | --- |
| `MANAGER` | SuperCall 命中的是派生密钥（内核由本应用修补并刷入） | **是**，Root、授权、KPM 均由本应用自己的内核独占提供 |
| `COMPANION` | 用用户主密钥显式回退认证通过（外部 APatch / FolkPatch 内核） | 否，是**辅助器**：能力全部开放，但 Root 来自外部内核、名单与其同域 |
| `OFFLINE` | SuperCall 未认证 | 否，任何内核能力都不可用；需在「修补 / 安装」完成修补刷入并重启 |

## 二进制来源与边界（重要）

- `kpimg` / `kptools` **不入库**，由 CI 从 `bmax121/KernelPatch` 官方 Release 拉取
  （`.github/workflows/build.yml` 与 `kernel/tools/fetch_kernelpatch.py`）；
  `kptools` 同时打包为 `lib/arm64-v8a/libkptools.so` 以绕开 Android 10+ 的 W^X 限制。
- 仓库内 `kernel/` 的 HUI LKM 源码与 `assets/exploit/*.ko` 是**历史资产**，协议能力仅
  `status,affinity`，其 JSON 中的 `root_provider: none` 如实描述该历史模块，**不代表
  本项目的 Root 能力**。这些模块已降级为兼容探测，不作为上游、不提供 Root。
- 管理器本身不能凭空产生 Root：安装 APK ≠ 取得 Root，必须先刷入修补后的启动镜像。
- 与 KernelSU 系的区别：本项目注入 `boot` 的 Linux kernel 镜像，不修改 ramdisk、
  不注入 init 包装、不依赖设备内核源码或 `.ko` 链表。

## 真机验收清单（尚未完成）

1. 使用与当前固件完全一致的原厂 `boot.img` / `init_boot.img`，在「修补 / 安装」页填入长度 ≥ 8 的非弱 SuperKey。
2. 确认 CI 产物包含 `kpimg`、`lib/arm64-v8a/libkptools.so`；执行修补，核对自动备份与写后回读日志。
3. 刷回修补镜像并重启；确认 `sc_ready` / `SUPERCALL_HELLO` 认证通过、首页显示 `MANAGER`。
4. 验证 `id` 的 uid 为 0；对某个应用执行授权 / 撤销，核对内核 su 名单回读一致。
5. 加载 / 卸载一个 KPM，验证 `0x1020` 命令族与内核回显。
6. 验证重启后 SuperCall 仍在线、专属派生密钥仍可认证、备份可回滚。
7. 记录设备型号、内核版本、kpimg 版本与证书指纹；更新 `docs/VALIDATION.md`。

## 独立性分级（本轮新增）

「真正独立」分成三级，判定入口为 `IndependentRootVerifier`：
**L1 运行独立**（内核与 Root 自有，`MANAGER` + `id` 实测 uid=0）、
**L2 系统层独立**（`/system/bin/su` 与 APM 由自有守护进程提供）、
**L3 内核实现自主**（自研编译 kpimg）。当前 **L1 已具备、待真机验收；L2 / L3 未达成**，
原因、端到端刷入取 root 流程与路线见 `docs/INDEPENDENCE.md`。
验证器只读取证，不写 su 名单、不加载 KPM、不改分区；写类验收仍需手动执行。

## 已知未完成项

- 上述真机验收尚无本轮结论；`device_verified` 保持 `false` 的历史资产不可当作兼容承诺。
- `syscall 45`、`kpimg` 本身与 KPM hook 的内核态特征仍需专门的隐藏 KPM 处理，App 层无法修改。
- OTA 双槽位修补与回滚流程尚未实现（`OtaInstaller` 明确标注不可用）。
- 尚未有针对 SuperCall 通道的设备端集成测试；本轮新增的 JVM 单元测试只覆盖身份契约与密钥派生。
