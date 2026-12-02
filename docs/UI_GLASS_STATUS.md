# 导航栏与主页玻璃材质更新

日期：2026-11-28（Asia/Shanghai）。

已按参考图二的设置卡片材质，更新导航栏和主页状态／下一步卡片。

## 已完成

- 主页两张卡片移除强制深色底，直接使用设置页同一 GlassCard 材质。
- 状态色保留在盾牌、圆点、授权标记上，移除覆盖整张卡片的光晕。
- 导航复用 GlassCard 的透明渐变、高光、细边；移除约 82% 不透明的灰黑底。
- 选中态使用淡白色玻璃胶囊与强调色图标，移除绿色发光球、拖尾和选中放大。
- 保留导航尺寸、安全区、五个入口、点击和横向拖动、RTL 坐标映射及 Tab 语义。
- GlassCard 新增可选形状和内容内边距；默认仍为原卡片圆角及 16dp，设置页等现有卡片沿用默认值。
- 导航服从材质设置：NONE 不再残留黑底，SOLID 仍为实色。

该材质与参考设置页使用同一半透明渐变实现，不额外宣称实现了系统级背景模糊。

## 验证结果

| 检查 | 结果 |
| --- | --- |
| Gradle 单元测试、Lint、Debug APK | BUILD SUCCESSFUL，1m 44s |
| JVM | 312 项，44 个测试类，0 失败／错误／跳过 |
| Lint | 0 Error/Fatal，27 Warning，12 Information |
| APK | v2 签名通过，交付拷贝 SHA-256 与源文件一致 |
| Android 15 | 安装和启动成功 |
| 实际布局 | 1920×1080 横屏；720×1600／320dpi（360dp）窄屏 |
| 导航操作 | 点击进入设置、返回、从设置横向拖动至主页均正常 |
| 材质模式 | GLASS、NONE、SOLID 已检查，结束时恢复 GLASS |
| 显示设置 | 已恢复物理分辨率 1080×1920、密度 280、旋转 free |

本轮未修改 Root 判断。截图中的“状态待确认／授权未核验”为真实运行状态。独立 Android Root 的可信启动、APK 身份核验、专用执行和授权恢复仍属上轮未完成项；本包为 Debug 测试版，未刷入或正式发布。

## 真实截图

下列图片由最终 APK 运行时直接 screencap，未经改造：

截图位于本轮 Windows 工作区 outputs/glass-ui；此处不提供不存在的仓库相对图片链接。

## APK

文件：Hypriv-v2-glass-debug-20261128.apk\
版本：v2／versionCode 2，Debug，ARM64 原生库\
大小：37062800 字节\
SHA-256：0490e0ef5926cf08d1b20585c4428ddf3fafb1ee03471cc34e59024044334fef

## 工程续接

源码仍在 WSL Ubuntu /home/xiaomi/HuiJuiSU-Next-Edition。本轮修改 MainActivity.kt、GlassCard.kt、ToolboxScreen.kt，其他既有改动继续保留。构建日志、修改前备份和验证摘要位于 work/ui-glass-20261128。

未将本轮截图检查等同于完整 RTL、可访问性、大字体或长期稳定性验收。
