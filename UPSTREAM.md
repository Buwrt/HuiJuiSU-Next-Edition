# 上游血统声明

本项目（HuiJuiSU Next Edition / Hypriv）的 **Root 内核实现以 `bmax121/APatch` 为上游分支**，与 `LyraVoid/FolkPatch` 同属 APatch 的非并行扩展分支。

**本项目不是 KernelSU、KernelSU Next、SukiSU-Ultra 或任何 KSU 变体的下游分支。**

## 关系表

| 角色 | 仓库 | 关系 |
| --- | --- | --- |
| 上游分支 | `bmax121/APatch` | Root 方案、管理器框架、SuperCall 协议来源 |
| 内核核心 | `bmax121/KernelPatch` | 提供 kpimg / kptools / KPM / SuperCall |
| 同系样板 | `LyraVoid/FolkPatch` | APatch 扩展分支，UI/UX 与 KPM 自动加载参考 |
| 界面与模块参考 | `tiann/KernelSU` | 仅参考 UI 与类 Magisk 模块形态，**非上游** |
| 系统工具参考 | `topjohnwu/Magisk` | magiskboot / 镜像工具函数，**非上游** |
| 仓库内历史资产 | `kernel/` HUI LKM、KSU bridge | 降级为兼容探测，不再提供 Root |

## 为什么不是 KernelSU 下游

- **修补对象不同**：KernelSU 系修改 `init_boot` 的 ramdisk、加载 `kernelsu.ko`；本项目直接把 `kpimg` 注入 `boot`（或少数设备的 `init_boot`）里的 **Linux kernel 镜像**，不碰 ramdisk、不注入 init 包装。
- **依赖不同**：KernelSU 系需要设备内核源码或 GKI/LKM 环境；本项目只需要与当前系统版本完全对应的原厂启动镜像。
- **模块体系不同**：本项目是 APM（系统模块）+ **KPM（内核补丁模块，inline-hook / syscall-table-hook）**，不是 ksud 的 `.ko` 模块链表。
- **授权通道不同**：本项目走 `SuperCall(syscall 45)` + 用户设定的 **SuperKey**，不是 KSU 的 reboot 暗号 ioctl。

## 与 FolkPatch 对齐的部分

- 以 APatch 为上游、KernelPatch 为内核核心；
- 只刷修补过的启动镜像即可获得内核级 Root；
- 管理器内可加载 / 卸载 / 控制 KPM；
- 界面在 HuiJuiSU 原有玻璃质感设计上适配（本轮**未改动 UI**）。

## 关于 GitHub 的 "forked from" 标签

GitHub 页面上的 `forked from bmax121/APatch` 由**仓库创建方式**决定：目标仓库 `Buwrt/HuiJuiSU-Next-Edition` 需要在 GitHub 端从 APatch 执行 Fork 后再改写内容，单纯向空仓库 `git push` 不会出现该标签。

源码层血统切换已完成；本地 `git remote upstream` 已指向 APatch。

平台限制：GitHub 的 `forked from` 标签不能通过 `git push` 添加，只能从 APatch
执行 Fork 建立；且 **GitHub 不允许把 fork 设为 private**，所以私库
`Buwrt/HuiJuiSU-Next-Edition-1` 永远无法拥有该标签，只能用本声明与
`upstream` remote 表达血统。公开库若要显示标签，需要在网页端删除空库 →
Fork `bmax121/APatch` → 改名 → 再推入本仓库内容。详见
`docs/BUILD_AND_DELIVERY.md`。

## 许可

上游 APatch、FolkPatch 均为 GPL-3.0；从 APatch 移植的 UAPI 头文件保留原作者版权与 `GPL-2.0-or-later` 声明。仓库根目录原有 LICENSE 缺失问题仍按 README 记录由维护者核对，本轮不新增、不替换任何许可文件。
