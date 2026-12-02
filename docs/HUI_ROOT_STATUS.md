# HUI／Hypriv 续接验收记录

日期：2026-11-28（Asia/Shanghai）。

## 当前结论

本轮已修复 App 的 Root 能力误判、原生协议回读校验、镜像重打包破坏 AVB footer 和覆盖源图的问题，并重新构建、签名校验和安装了 Debug APK。**HUI 的 Linux 开发后端已通过独立授权与拒绝测试；Android 独立 Root、重启恢复及实际刷入仍未完成。** 本轮没有创建或发布 GitHub 仓库。

用户既定方向保持为：HUI 自行实现 Root 后端，SukiSU 仅作机制参考；取得真实独立 Root 或完成可验证的管理器切换后，再按既定条件发布。

## 代码改动

1. App 根据开发标志、Android 约束支持、自授权和当前约束状态判断能力；即使 helper 输出 UID 0，开发后端也不能被标为 Android Root 成功。选中 HUI 后明确拒绝时不转用外部 su，并向调用方保留具体原因。
2. 实际 CMake 使用的 native/root 客户端严格核验 GET_POLICY 返回的 ABI、结构大小、flags、reserved、UID、epoch 和布尔值，以及 GET_INFO 的绑定／签名一致性。相邻 native/hui_root 是另一套未参与当前 APK 打包的原型。
3. 原生 repack 在创建或改写输出前拒绝当前无法重建签名元数据的 AVB／boot v4 签名镜像；移除清零 footer 的旧代码，CLI 和 JNI 正确返回失败；源图与输出指向同一 inode（含硬链接、软链接和路径别名）时拒绝。
4. AVB footer 的偏移与长度先做边界核验；App 的 DirectInstaller 在调用现有修补工具前同样检查并拒绝受保护镜像。
5. 新增／扩展 Kotlin、mocked ioctl、真实 helper QEMU 和原生 repack 回归测试。没有集成 KernelSU／SukiSU Root 框架代码。

## 本轮验证

| 检查 | 结果 | 证明范围 |
| --- | --- | --- |
| Gradle testDebugUnitTest、lintDebug、assembleDebug | BUILD SUCCESSFUL，1m 33s | 当前工作区 Debug 构建 |
| JVM | 312 项，44 个测试类，0 失败／错误／跳过 | JVM 回归；不是设备端授权验收 |
| Lint | 0 Error/Fatal，27 Warning，12 Information | 未宣称零警告 |
| Native mocked ioctl | 49/49；ASan/UBSan 同样 49/49 | 客户端响应校验 |
| Native helper host CLI | 6 组通过 | 参数与拒绝路径 |
| ARM64 QEMU helper credentials | 30/30 | Linux 开发后端授权、UID 0 执行、退出码及撤销 |
| ARM64 QEMU helper SELinux denial | 30/30 | 实际运行 helper 验证拒绝；不是 Android Root 成功 |
| QEMU 内核 faults | 两组均无 | 对应隔离测试日志 |
| 原生 repack ASan/UBSan | 22/22，无诊断 | v3/v4 往返、ramdisk 增长、签名拒绝和原图保护 |
| 离线封装 fixture | 4/4 | gzip／raw CPIO／legacy LZ4、符号链接 init 等合成输入 |
| APK | ZIP 内包含 libhsud.so 和 libhui_su.so；v2 签名验证通过 | Debug 证书，非正式发布证书 |
| Android 15 安装与界面 | 安装和冷启动成功；主页、工具、设置可导航 | 1920×1080 横屏基础运行检查 |

正向 QEMU 凭据测试使用显式标注的 capability-only Linux 测试环境；另一组保留 SELinux 的测试确认拒绝。两者不能替代标准 Android 授权、SELinux 或启动验收。

## Android 实例与真实截图

实例：Hypriv-Test-20261128，Android 15。系统报告 x86_64 ABI、libnb.so native bridge，APK 安装主 ABI 为 arm64-v8a；SELinux 为 Permissive。这是模拟器的既有环境，本轮没有修改其 SELinux、seccomp 或 Root 开关。

应用进程实际 UID/GID 的四项值均为 10051，未取得 UID 0；/dev/hui_root 不存在。主页显示“状态待确认／授权未核验”，没有显示独立 Root 成功。测试工具 uiautomator 在部分导出后的退出阶段产生 SIGBUS／SIGSEGV；Hypriv 进程保持存活，所查看的 AndroidRuntime 日志未发现应用崩溃。此环境不足以验收 Android 安全隔离或独立 Root。

以下为该最终 APK 的直接 screencap，未改造状态或拼接画面：

截图保存在本轮 Windows 工作区 outputs/android15 中；本文件不提供不存在的仓库相对图片链接。

本轮仅检查这些横屏页面的基础显示与导航，未完成竖屏、大字体、后台恢复、全部工具操作或长时间稳定性测试。

## APK 标识

- 文件：Hypriv-v2-debug-20261128.apk
- 包名：com.huijui.sunext.edition
- 版本：v2 / versionCode 2
- 构建类型：Debug；仅 ARM64 原生库
- 文件大小：36727921 字节
- SHA-256：44273da3db83587063198b124af84ad428a0c057883f6b59f15f47476b0a6e6c

## 仍需完成的关键工作

1. 建立可信开机链：从真实安装包核验包名、证书与完整 UID 后绑定管理器，并处理卸载、UID 复用、重启后的授权恢复。
2. 实现并在匹配目标上验证 HUI 的 Android 专用执行服务及 SELinux 接入；当前 ABI2 模块仍明确标为开发／Android unsupported。
3. 将已证明可行的原生离线封装接入 App 的生产修补流程。现有 DirectInstaller 仍有 ksud 命令依赖；本轮只补了签名元数据前置拒绝，未宣称已替换整条链。
4. 支持并核验 AVB 描述符重建和适用的签名流程；当前受保护镜像会明确拒绝。现有本地 init_boot_origin.img 已含 init.real 和 kernelsu.ko，不能当干净原厂输入。
5. 使用干净、与目标匹配的镜像和内核完成启动、授权、重启与恢复验收，再满足正式签名及发布条件。当前模拟器运行检查、合成镜像往返和 Linux UID 0 均不代表成功刷入。

## 工程内证据与复现入口

源码仍在 WSL Ubuntu 的 /home/xiaomi/HuiJuiSU-Next-Edition。保留了原有未提交改动，本轮没有提交、推送或重写历史。

- work/hui-root-continue-20261128/full-validation.log
- work/hui-root-continue-20261128/final-evidence.json
- work/hui-root-continue-20261128/native/validation-summary.json
- work/hui-root-continue-20261128/repack-regression-final/summary.json
- work/hui-root-continue-20261128/patch-probe/run-20261128-fixed-native/result.json
- core/root/native/root/README.md：实际 helper 测试复现方法。
- core/root/native/tests/test_repack.py：--tool、--out 指定原生工具和隔离输出。
