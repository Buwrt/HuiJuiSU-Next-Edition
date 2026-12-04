# 超级用户页「内核拒绝写入授权（rc=-1 / -EPERM）」排错与修复

## 先说截图里最重要的信息：你已经成功了

状态行 `Root 管理器（本管理器内核 · 专属密钥已隔离）· 版本 3337`：

- `3337 = 0x0D09` → KernelPatch **0.13.9**
- 「本管理器内核 / 专属密钥已隔离」= 命中 `hj1.*` 派生 SuperKey，
  也就是**本应用修补的 boot 已经刷入并重启生效**。之前一直没能真机确认的
  「独立生效 Root 管理器」，这张截图就是证据。

所以报错里那句「请确认镜像已 fastboot 刷入并重启」是**错的**，是我上一轮
写死的误导文案。不需要再刷一次。

## 我上一轮的另一个解释也是错的

旧提示写「写白名单要求调用线程自身是 root」。对照
`bmax121/KernelPatch` 的 `0.13.9` tag 源码：

```
kernel/patch/common/supercall.c
  supercall(): SUPERCALL_SU_GRANT_UID 在第二个 switch，
               直接 return call_grant_uid() → su_add_allow_uid()
               不检查 root 身份，也不检查 is_authed
  before():    int uid = current_uid();
               if (get_ap_mod_exclude(uid)) return;      ← 第一道：排除名单
               is_authed = !auth_superkey(key);          ← SuperKey 认证
               if (!is_trusted_caller) return;
               args->skip_origin = 1;
               args->ret = supercall(is_authed, cmd, ...)
```

命令号我也逐条比对过 `kernel/patch/include/uapi/scdefs.h`：
`SUPERCALL_SU_GRANT_UID = 0x1100` 等全部一致，`struct su_profile` 一致。
**授权写入根本不要求线程是 root**，要求的是「这次 syscall 通过 `before()`
闸门」——按 `current_uid()` 判定 SuperKey 认证与排除名单。

## 真正的原因

旧实现把一次写拆成**两次独立 JNI 调用**：

```
Kotlin: escalateForWrite(key)   → JNI kpSu   → syscall SUPERCALL_SU（提权线程 A）
Kotlin: grantSu(key, uid, ...)  → JNI kpGrantSu → syscall SUPERCALL_SU_GRANT_UID
```

中间经过 `grantMutex.withLock` / `RootStatusRepository.refresh` 等
**协程 suspend 点**。`cred` 是 per-thread 的，两次调用可能落在不同的
`Dispatchers.IO` 线程上；写命令若落在未提权的 app uid 上，`before()`
按这个 uid 判定（不在 su allow list、可能被排除名单命中）→ 整个
SuperCall 被拒，返回 `-EPERM`。

`diagnostic()` 里显示「提权 rc=0」也不能替写命令背书：它是在**报错之后
另起一个线程**重新提权测出来的，只证明那个线程能提权。

## 本轮修改

| 文件 | 改动 |
| --- | --- |
| `huijui_kp_bridge.cpp` | 新增 `ensureWriteCred()`：每个写命令在**同一个 native 调用、同一个 OS 线程**里先 `sc_su` 提权，再用 `getuid()` 自检（不是只看返回码），然后立刻发写命令；scontext 四档兼容；失败在同一线程重试一次 |
| 同上 | 所有写类命令（grant/revoke/KPM load/unload/control、setExclude、suResetPath、setAllAllowSctx、controlFeature、setSuperKey）统一补同线程提权 |
| 同上 | 新增 `nativeAtomicGrant` / `nativeAtomicRevoke`：返回 `rc\|uid_before\|su_rc\|uid_after\|ctx`；新增 `nativeWriteProbe`：报告 tid、uid 变化、HELLO、版本、白名单读回 |
| `KernelPatchNatives.kt` | 声明并封装原子写结果解析与探针 |
| `KernelPatchBackend.kt` | `grant/revoke` 改走原子写；保存 `lastWriteResult`；`diagnostic()` 改用同线程探针，不再用跨线程提权结果冒充 |
| `HuijuiDeviceBridge.kt` | 删掉「写白名单要求 root」「请确认镜像已 fastboot 刷入并重启」两句误导；按真实 rc + 写线程诊断 + 探针给可操作建议 |
| `KernelHideManager.kt` | **防自锁**：写内核排除名单时强制跳过本应用 uid、uid 0、uid 2000 |
| `HideScreen.kt` | 应用选择器不再列出本应用，避免手滑选中 |

### 为什么 uid 0 一定能过闸门

`su_compat_init()` 默认给 uid 0 和 2000 加白名单，而排除名单是
app uid 粒度。提权后 `current_uid() == 0`，既不在排除名单也在白名单里，
`before()` 必然放行。把提权和写放进同一个 native 调用就消除了线程切换。

### 防自锁为什么重要

`before()` 第一道就是 `get_ap_mod_exclude(current_uid())`，在
`auth_superkey()` **之前**。若把本应用自己写进内核排除名单，
连 HELLO / 读名单 / 提权都会全被拒，撤销也做不到。上一轮加的
「内核级隐藏」正好有这个入口，本轮补上保护。

## 修正后的失败提示

不再说「请确认镜像已刷入」，而是给出：

- 本次写命令的真实 rc 与含义（`-EPERM` / `-EINVAL` / `-ENOSYS`）
- 本次写线程 `uid X → Y`、提权 rc、使用的 scontext
- 写通道探针（tid / HELLO / 版本 / 白名单读回）
- 可操作建议：提权没生效就重试；提权正常就检查是否把本应用误加进隐藏名单

## 不变

上游 `bmax121/APatch` / KernelPatch 0.13.9；`kpimg`、`kptools`、
`libapd.so` 仍由 CI 从官方 Release 拉取；专属派生密钥、一键独立化、
系统补丁、内核级隐藏、双包签名、v1.0.0 资产策略全部不动。
