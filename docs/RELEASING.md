# Hypriv v2 正式发布

正式发布必须使用项目持有者的生产签名。缺少签名配置时，工作流会失败，不会回退到 Debug 签名。

## 1. GitHub 仓库授权

目标仓库：`HUIJUI-NEXT/HuiJuiSU-Next-Edition`。

如果使用 fine-grained PAT，请将资源所有者设为 `HUIJUI-NEXT`，仓库范围包含上述仓库；按组织要求完成审批。令牌至少需要：

- `Contents: Read and write`：推送源码和 tag。
- `Workflows: Read and write`：推送 `.github/workflows` 中的发布流程。
- `Actions: Read and write`：通过 API 手动触发和查看工作流时使用。

账户拥有仓库管理权限，不代表该账户创建的每枚 PAT 都拥有同样的仓库访问范围。

GitHub 官方说明：

- [管理个人访问令牌](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/managing-your-personal-access-tokens)
- [文件写入权限与 Workflows 权限](https://docs.github.com/en/rest/repos/contents#create-or-update-file-contents)
- [手动触发工作流所需 Actions 权限](https://docs.github.com/en/rest/actions/workflows#create-a-workflow-dispatch-event)

## 2. 配置生产签名

在仓库 Settings → Secrets and variables → Actions 配置以下仓库 Secrets，或向本仓库开放相应组织 Secrets：

| Secret | 含义 |
| --- | --- |
| `KEYSTORE_BASE64` | 正式 keystore 文件的 Base64 内容 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 正式签名密钥别名 |
| `KEY_PASSWORD` | 该密钥的密码 |

不要把 keystore、密码或访问令牌提交到仓库。已有安装用户的升级需要沿用原签名证书。

## 3. 构建与发布

1. 将已核验的源码推送到 `main`。分支推送将运行签名构建并上传 Actions artifact；不会直接创建 GitHub Release。
2. 确认该提交的工作流通过，并确认 `VERSION` 与 `app/build.gradle.kts` 中的应用版本一致（当前均为 `v2`）。
3. 在该提交创建 `v2` tag 并推送。工作流会从 tag 构建，完成测试、Android Lint、内核资产检查及 APK 验签，再创建 GitHub Release。
4. 也可在 Actions 中手动运行 `Hypriv Release CI`：`release_tag` 留空仅构建；填写一个已存在的 `v*` tag 才发布。构建和发布阶段都会核对 tag 对应的 commit。

发布附件包括正式签名 APK、完整包 ZIP、APK 签名信息、构建来源信息和 SHA-256 校验文件。完整包保留内核模块的 `.ko.json`、索引和原模块校验文件。

相同 tag 已存在 Release 时，流程会失败，不会覆盖先前发布的附件。

## 4. 能力与验证边界

安装管理器 APK 本身不会让普通未 Root 设备自动获得 Root。内核候选模块必须与目标设备内核准确匹配；单元测试、Lint、构建和静态校验不等同于物理设备刷入、重启或救砖验证。
