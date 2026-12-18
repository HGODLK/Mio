# DeskOne（Android，dsh-go 的 Compose 魔改版）

DeskOne 是 [ccch1mneyyy/dsh-go](https://github.com/ccch1mneyyy/dsh-go) 的二次开发版（AGPL-3.0）：运行时、引擎补丁、桥和外部 Agent 原样沿用上游子模块 `third_party/dsh-go`（固定在 `5f65097`），客户端协议用 Kotlin 重写在 `com.deskone.dsh`，界面是 Jetpack Compose。

> 基于 dsh-go 二次开发，遵循 AGPL-3.0 许可。未使用上游官方名称、Logo 与吉祥物美术资产。

## 构建

1. 运行时产物（可选；需要 x86_64 Linux 主机和网络）：
   - 直接调用上游脚本：`third_party/dsh-go/runtime/build-runtime.sh arm64-v8a`，或 `scripts/build-runtime.sh`（只包一层调用）。
   - 产物在 `third_party/dsh-go/runtime/out/arm64-v8a/{assets,jniLibs}`，gradle 会作为 assets 与 jniLibs 打进 APK。
2. Android 构建：`.\gradlew.bat :app:assembleDebug`
   - 没有运行时产物也能编译；App 启动后显示“运行时未打包”，需要先在 Linux 主机打好运行时再重新打包 APK。

- `namespace = com.deskone`，`applicationId = io.github.shuyunr.deskone`，minSdk 26，只打包 `arm64-v8a`（模拟器调试可加 `-PdeskoneRuntimeAbi=x86_64`）。
- APK 输出 `app/build/outputs/apk/debug/app-debug.apk`，导出时按 `x.x.x-吃喝代号` 命名（当前 `0.0.1-冰美式.apk`）。

## 主要结构

| 路径 | 说明 |
| --- | --- |
| `app/src/main/java/com/deskone/dsh/` | Kotlin 客户端协议：登录鉴权、RPC、mux 重连、会话 follow 与补洞、对话记录折叠、外部 Agent HTTP 与通道 |
| `app/src/main/java/com/deskone/engine/runtime/` | 从上游移植的原生宿主：解压 rootfs、启动 `dsh web`、前台服务、诊断 |
| `app/src/main/java/com/deskone/state/` | 轻量 StateHolder：引擎会话、DSH 会话、外部 Agent、线程、设置 |
| `app/src/main/java/com/deskone/ui/` | Compose 界面（聊天、侧栏、设置、工作台） |
| `app/src/main/java/com/deskone/data/workspace/` | 读写 DSH 工作区在 rootfs 里的宿主路径、JGit、行级 Diff |
| `third_party/dsh-go/` | 上游子模块（固定 `5f65097`） |
| `docs/DECISIONS.md`、`UPSTREAM.md` | 设计决定与上游文件对应表 |

## 模型与凭据

- DSH 的 API Key 存进 DSH 自己的凭据库（设置 → 模型渠道），DeskOne 不保存模型 Key。
- 外部 Agent（Claude Code / Codex / Antigravity）在 设置 → 外部 Agent 里安装、登录、填 API Key 或配置模型渠道。
- DeskOne 不额外注入任何系统提示词、工具说明或 AGENTS.md；提示词只来自引擎自身，`visualReplies=false`、无手机控制。

## 说明

- 代码 / 文档 / Git 面板读的是 DSH 工作区在 rootfs 里的文件；浏览器面板、终端抽屉保持原状。
- 首次打开：检测运行时 → 安装（解压 rootfs，显示进度）→ 启动 → 登录 → 进入对话。
- 引擎日志在 设置 → 运行引擎 里查看。
