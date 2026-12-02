# 推送与双包构建（第二阶段）

## 交付目标库

| 用途 | 仓库 | 可见性 |
| --- | --- | --- |
| 公开源码 | `Buwrt/HuiJuiSU-Next-Edition` | public |
| 私库（含自签密钥） | `Buwrt/HuiJuiSU-Next-Edition-1` | private |

两库默认分支均为 `main`，初始内容只有 GitHub 自动生成的 `README.md`。

## 双包构建

`.github/workflows/build.yml` 在 `push main` 或手动 `workflow_dispatch` 时执行：

1. JDK 17 + Android SDK 36 / build-tools 35.0.0 / NDK 26.1.10909125 / CMake 3.22.1；
2. 用 `gh release download 0.13.9 --repo bmax121/KernelPatch` 取回
   `kpimg-android` / `kptools-android`，落到 `app/src/main/assets/kp/`；
   这两个二进制按 `.gitignore` 不入库，但会打进 APK；
3. 从 Actions Secrets 解码自签 keystore 到 runner 临时目录；
4. `./gradlew :app:assembleDebug :app:assembleRelease`；
5. `apksigner verify` 校验两个包，写 `APK-SIGNATURE.txt`、
   `SHA256SUMS`、`build-info.txt`；
6. 分别上传 `HuiJuiSU-debug` 与 `HuiJuiSU-release` 两个 artifact。

产物命名：

- `HuiJuiSU-Next-Edition-debug.apk`（Android 默认 debug.keystore）
- `HuiJuiSU-Next-Edition-release.apk`（自签 `huijui-release.jks`）

**两包签名不同，不能互相覆盖安装。**

## 密钥分布

- 4 个 Actions Secrets 写入**两个**仓库：`KEYSTORE_BASE64`、
  `KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`；
- keystore 文件本身只提交到**私库** `signing/`，公开库不含私钥材料；
- 密码不进任何仓库，详见私库 `signing/README.md`。

## 关于 GitHub 的 "forked from" 标签（重要限制）

GitHub 页面上的 `forked from bmax121/APatch` 是**平台元数据**，只能通过在
GitHub 网页/API 对 `bmax121/APatch` 执行 Fork 建立，**无法通过 `git push` 添加**。

当前两个目标库是独立创建的空库，`fork` 字段为 `false`。因此：

- **源码层血统**已经满足要求：SuperCall 协议、`kpimg` 注入、KPM 管理、
  `UPSTREAM.md` 声明、本地 `upstream` remote 全部指向 APatch；
  KernelSU 桥接已降级为只读兼容探测，不是 Root 提供者，也不是上游。
- 若必须在公开库页面显示 fork 标签，需要在 GitHub 端操作：
  删除该空库 → Fork `bmax121/APatch` 到 Buwrt → 在 Settings 改名为
  `HuiJuiSU-Next-Edition` → 再把本仓库内容推上去。
- **私库无法拥有该标签**：GitHub 不允许把 fork 设为 private，
  私有 fork 仅对企业组织开放。私库只能用 `UPSTREAM.md` + git upstream
  remote 表达血统。

本轮未擅自删除或重建任何仓库。

## 本轮附带修复

- `core/root/native/CMakeLists.txt` 注册 `libhuijui_kp.so`。
  `app/build.gradle.kts` 的 `externalNativeBuild` 指向的是
  `core/root/native/CMakeLists.txt`，若不在此注册，第一阶段新增的
  KernelPatch JNI 主通道根本不会进入 APK。
- `core/root/uapi/scdefs.h` 改用 `defined(__ANDROID__) || defined(ANDROID)`
  判断，兼容两套 CMake 入口。
- `kernel/tools/fetch_kernelpatch.py` 支持「已存在则跳过」与 `--force`。

## 仍需注意

- `kpimg` / `kptools` 由 CI 下载；若 KernelPatch Release 资产改名或版本
  升级，需同步修改 workflow 版本与 `app/src/main/cpp/kp_version.h`。
- 构建结果以 GitHub Actions 实际运行为准；本仓库未在真机刷写或验证
  KPM 加载。
