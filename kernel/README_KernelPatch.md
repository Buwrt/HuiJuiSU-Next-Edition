# 内核层说明：KernelPatch 主通道

## 现状

`kernel/` 下的 HUI LKM 源码、8 个 KMI 候选目标与 `app/src/main/assets/exploit/*.ko`
是仓库历史资产，**本轮不删除、不修改**。

改造后它们**不再是 Root 提供者**：

- HUI 协议 v1 只提供 `status` / `affinity`；
- HUI ABI 2 的 ioctl 授权通道仅作兼容回退；
- `assets-audit.json` 的 `complete_matrix` / `device_verified` 记录保持原样，
  不代表内核级 Root 已真机验收。

## 新的 Root 提供者

Root 由 **KernelPatch 的 `kpimg`** 提供：

1. `kptools unpack` 解包原厂 `boot`（或少数设备的 `init_boot`），取出 `kernel`；
2. 校验 `CONFIG_KALLSYMS=y`（缺 `KALLSYMS_ALL` 会告警但继续）；
3. `kptools -p -i kernel.ori -S <用户SuperKey> -k kpimg -o kernel` 把
   KernelPatch 核心镜像注入内核代码段；
4. `kptools repack` 重打包为 `new-boot.img`；
5. 用户刷回该分区，重启后 `SuperCall(syscall 45)` 在线。

这一步**不需要内核源码、不需要编译 `.ko`、不修改 ramdisk**，因此与
KernelSU 的 LKM / init_boot 方案是两条不同的技术路径。

## KPM

KPM（Kernel Patch Module）是运行在内核空间的模块，提供 inline-hook 与
syscall-table-hook。它们通过 `SUPERCALL_KPM_LOAD 0x1020` 加载，
由 `KernelPatchBackend` 管理，不经过 `insmod`、不进入内核模块链表。

## 二进制来源

`kpimg` / `kptools` / 各 KMI 的 `kernelpatch.ko` 来自
`https://github.com/bmax121/KernelPatch/releases`，由
`kernel/tools/fetch_kernelpatch.py` 拉取，不入库（见 `assets/kp/.gitignore`）。

## 兼容矩阵

上游 APatch 支持 ARM64、Linux kernel 3.18–6.12；FolkPatch 文档标注 3.18–6.15。
本仓库 `kernel/` 记录的 Android 12–17 / 5.10–6.18 是 **HUI LKM 的候选构建目标**，
不能当作 KernelPatch 的兼容承诺。实际能否注入取决于具体内核的
kallsyms 符号、CFG/CFI、页大小与镜像布局，需逐台设备验收。
