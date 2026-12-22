# Mio（Android）

Mio 是面向手机和平板的 Kotlin + Jetpack Compose Agent 工作台，基于 [ccch1mneyyy/dsh-go](https://github.com/ccch1mneyyy/dsh-go) 二次开发，借鉴了其设计思路与技术实现，遵循 AGPL-3.0。Mio 为独立项目，上游固定提交为 `5f65097`。

应用使用独立的 Agent 主机 `runtime/agent-host`。四种 Agent 均按需下载，Claude Code、Codex、agy 和 DSH 可手动登录，除 agy 外也可使用服务商 API Key。

## 构建

- Android：调试 `.\gradlew.bat :app:assembleDebug`，正式 `.\gradlew.bat :app:assembleRelease`（开启 R8 混淆裁剪与无用资源收缩）；单测 `.\gradlew.bat :app:testDebugUnitTest`。默认打包 `arm64-v8a`，MuMu 调试可加 `-PdeskoneRuntimeAbi=x86_64`。
- 正式签名：在仓库根目录放本机 `keystore.properties`（已被 git 忽略，不入库；字段 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`，密钥库本身放仓库外），缺失时只产出未签名包。R8 映射在 `app/build/outputs/mapping/release/`，崩溃堆栈用其中的 `mapping.txt` retrace。
- 运行时：在 x86_64 Linux 上 `bash runtime/build-runtime.sh arm64-v8a`，详见 [runtime/README.md](runtime/README.md)。产物在 `runtime/out/<abi>/`，Gradle 直接打包；未生成产物时 App 仍可编译，启动后显示“运行时没起来”和原因。
- `minSdk 26`、`targetSdk 37`、Kotlin/AGP 版本未动。APK 输出 `app/build/outputs/apk/debug/app-debug.apk`（正式为 `app/build/outputs/apk/release/app-release.apk`）；导出按 `版本-吃喝代号` 命名（当前版本 `0.0.1-冰美式`）。

## 运行时

- rootfs 是 Ubuntu Base 24.04.5 + Node 24.22.3 + Ubuntu 官方源的 `git python3 python3-pip python3-venv ripgrep curl jq unzip openssh-client tzdata ca-certificates`（main/universe 递归解析依赖）。不含 Java/Go/Rust/gcc，它们在设置里按需 `apt-get` 安装、可卸载。
- `manifest.json` 的 `launch.argv` 是 guest 命令，由 App 加 Termux PRoot 前缀启动 `node /opt/deskone/agent-host/bin/dsh-go-agents.js serve --host 127.0.0.1 --port 0 --data /root/.deskone/agent-host`。
- 就绪优先读 `<dataDir>/host.json`（0600），再回落 stdout 的一次性 URL；健康检查 `GET /dsh-go/v1/agent-host?ping=1` 带 `Authorization: Bearer`。WebSocket/HTTP 都只用 Bearer，不生成 Origin。
- 运行时无法原位升级时整套重装：先把整个 `/root` 移出再清旧 rootfs，移出失败就停止；装好后放回。

## 功能与结构

| 路径 | 说明 |
| --- | --- |
| `app/src/main/java/com/mio/dsh/` | agent-host 连接与通道：Bearer、`ready`、请求/推送、安装/登录/服务商 op、事件折叠与工具展示 |
| `app/src/main/java/com/mio/engine/runtime/` | agent-host PRoot 启动、健康检查、前台服务、rootfs 安装/升级；另有通用后台资源代码 |
| `app/src/main/java/com/mio/state/` | 轻量控制器：`AgentChatController`（唯一会话入口）、`ProviderController`（服务商与密钥暂存）、`ToolchainController`、设置与线程 |
| `app/src/main/java/com/mio/ui/` | Compose 界面；`DeskGlass` 毛玻璃及最多两层模糊预算；聊天/设置/侧栏/工作台 |
| `app/src/main/java/com/mio/data/` | 图片压缩与 EXIF、工作区 Git/文件、终端、浏览器 |
| `runtime/` | Mio 自有构建脚本、锁文件、独立 agent-host（含 AGPL 原许可） |

- **模型与 Agent**：设置 → 模型与 Agent 四个 Agent 各一行；展示安装版本、登录状态和 `install-progress`。Codex 设备码、Claude Code / agy 粘贴码登录，网页走系统 `ACTION_VIEW`；agy 不接服务商。四者均可退出登录和卸载（卸载只删程序，保留登录与会话；使用中的需先切换）；低于推荐版时显示“可更新”。运行中追加的消息可排队，也可引导并入当前回合（四端一致；agy/DSH 等待授权时排到下一轮）。DSH 以 `dsh --profile acp` 运行，可用官方账号或服务商；换版后适配补丁不匹配时会在会话里提示。
- **服务商**：支持 Anthropic、OpenAI Chat、OpenAI Responses、Gemini；DeepSeek/OpenAI/Anthropic/Gemini 模板可改。模型可配 ID、显示名、上下文/最大输出、文本/图片、推理档位及 API 参数值；绑定 Claude Code / Codex / DSH（agy 排除）。保存走 `channel-save`，并扩展主机支持 `clearKey` 与 `acp:dsh` 绑定。运行时未起时密钥经 AndroidKeyStore 加密暂存，主机就绪后自动推送并删除暂存。
- **输入与图片**：权限模式、模型、思考强度来自当前会话 capabilities 和模型配置；选图（Photo Picker）、剪贴板（`+` 或 Ctrl+V）和分屏拖入统一压缩，长边 2048、≤5 MB（默认按主机 2 MiB 上限压到更小）。不支持图片的模型会禁用入口并阻止发送已有图片。
- **毛玻璃**：`DeskGlass` 26dp 模糊、28dp 圆角、深浅色容器 72–78% 透明度、onSurface 12% 的 1dp 描边；API 31+ 用 RenderEffect，抽屉遮罩与系统 Dialog 模糊真实背景，停靠侧栏/输入框只模糊内部环境底色层；API 26–30 纯色退化；同一屏最多两层实时模糊，正文消息区不用。
- **不注入提示词**：Agent 主机原样转发用户输入；`ChatCoordinator`、`LocalToolExecutor`、旧工具循环与旧聊天控制器已不存在。运行日志脱敏 token；API Key 不入日志、明文偏好或 Git。

## 凭据与隐私

- 服务商 Key 最终保存在 agent-host 的凭据库；App 本地偏好只存名称、协议、地址、模型配置等非敏感元数据。暂存密钥只存 AndroidKeyStore AES-GCM 加密值，主机确认保存后立即删除。
- 不新增网络后端、遥测、CI 或字体文件。WebView 调试、`CdpLoopbackProxy`、终端 30 秒超时及 `res/xml` 明文配置保持 PR #2 原样。
- 第二轮完整验收、体积和需真机项见 [docs/round2-report.md](docs/round2-report.md)。
