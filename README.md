# AdbBridge

一体化 Android 便携 ADB 控制台、嵌入式 **Scrcpy v3.3.1** 实时远程控屏与 AI 远程设备网关（Kotlin 2.0 + Jetpack Compose + Ktor CIO + 内置 `arm64-v8a` ADB + `scrcpy-server v3.3.1` + `libsu`），采用 **Native 磨砂玻璃设计体系（见根目录 `DESIGN.md`）**，全面适配 **Android 平板（Pad）与手机竖/横屏**。

## 核心能力
- **无底栏、无侧栏「设备优先」首页（Apple HIG Inset-Grouped 布局）**：
  - 在线设备收敛为简洁单行嵌入式分组列表（在线绿点、延迟、隔离 `···` 渐进菜单与右侧 `›` 披露箭头），点击整行直入 `ADB Shell`，顶栏浮动 `AI 网关` 胶囊；
  - 强化网络 ADB 接入（直连 / 并发 `/24` 扫网 / Android 11+ 配对自动直连 / 混合 ADB mDNS + 原生 NSD 发现 / 剪贴板智能识别 / 失败诊断）；
  - 常用与历史无线设备自动记忆（备注名、置顶收藏、单机/批量一键重连、一键清理离线设备）；
  - 一键有线转无线 / 动态无线端口固定 `5555` + 本机 Root 无线 ADB 守护开关。
- **全屏设备工作区（首页直入 ADB Shell，独立启动应用管理 / 文件管理 / Scrcpy 远控）**：
  - **ADB Shell 与快捷指令列表**：5038 TCP `shell,v2` 毫秒级直连超宽终端 + 同卡一体化 2–3 行多行命令输入区 + 平板右侧 / 手机下方可滚动快捷指令列表（置顶一键 `开启网络 ADB (tcpip 5555)` 免配对码直连，内置 12 项常用指令 + Logcat 抽屉 + UI 控件树搜索点控抽屉 + 自定义指令持久化与历史记录）；
  - **应用管理（`DeviceAppsScreen`）**：内置 `3.3 KB` 免 Root `app_process` 辅助 Dex 实时提取目标机中文应用名、版本号与真实图标（含本地缓存与自动降级），以平板 8 列 / 手机 3 列自适应网格展示，支持中文名/包名搜索与 SAF 安装本地 APK（`-r -t`）；点击任意图标弹出居中操作卡（启动应用、内联卸载含保留数据 `-k`、强行停止、提取 APK 到本机、复制包名/路径）；
  - **远端文件管理（`DeviceFilesScreen`）**：Apple Files 风格单浮板嵌入式分组目录列表（`0.5dp` 内缩分割线）、快捷目录跳转（`/sdcard`、`Download`、`DCIM`、`Pictures`、`/data/local/tmp`、`/`）、面包屑与任意路径跳转、SAF 双向上传/下载（`adb push` / `adb pull`）、文本/日志前 64KB 终端预览、新建文件夹、重命名、受保护目录安全删除与远端 `.apk` 一键中转安装；
  - **Scrcpy 实时远控（`DeviceScrcpyScreen`）**：内置 `scrcpy-server v3.3.1` + `MediaCodec` + GPU `TextureView` 硬件 H.264 实时推流（支持 `0°/90°/180°/270°` 本地显示区域四向旋转与同步触控逆映射、默认 `1280p`、紧贴真实比例圆角视口、固定窄栏纵向滚动 25 键与一键隐藏、真沉浸边到边全屏控屏）、双向中文剪贴板同步，以及 5038 内存抓图点划直控一键兜底。
- **独立全屏 AI 远程 API 网关**：Scenic 氛围主视图、手动启停前台服务、回环自检、256-bit Bearer Token 管理/轮换、局域网私网校验、只读模式护栏、请求活跃曲线与实时审计流。
- **配套 AI Skill**：见 `skill/adb-bridge/SKILL.md` 及 `skill/adb-bridge/scripts/adb_bridge_cli.py`。

## 构建与安装

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew testReleaseUnitTest assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

## 设计规范与 Obsidian 文档
- 设计规范：[DESIGN.md](DESIGN.md)
- Obsidian 知识库：`/Users/zhaomoufang/Documents/知识库/10-产品与项目/07-小工具/adb-bridge-便携ADB控制台与AI远程网关/`
