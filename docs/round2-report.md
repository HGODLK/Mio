# DeskOne 第二轮验收报告：独立 Agent 主机

日期：2026-12-18。分支 `deepseek/agent-host`，起点 `claude/codex-style-ui`（`9b018a4`）。所有阶段提交都在本分支；`master`、`deepseek/dsh-engine`、`claude/codex-style-ui` 未动，`third_party/dsh-go` 子模块仍是 `5f65097` 且无改动。

阶段提交：`b9d5a8d` 构建独立运行时；`e4fdd96` App 接入 agent-host；`1e63e41` Agent/工具链设置；`9160053` 服务商与主机渠道增强；`086c596` 图片输入；`c7db4c3` 毛玻璃。联调修复与文档在本分支收尾提交（本报告所在提交，`git log -1`）；未推送远端。

## 1. 各阶段完成内容

### A. 运行时构建

- 新增 DeskOne 自己的 `runtime/`：从上游 5f65097 复制整个 `agent-host/`（零 npm 依赖，保留 AGPL 许可与版权头），并以其为蓝本精简重写 `build-runtime.sh` 与 `lib/rtbuild.py`。删除 DSH 安装、旧桥、pnpm、补丁应用、Direct/tawc 打包与执行；保留 Ubuntu Base 24.04.5、Node 24.22.3、Termux PRoot/talloc/shmem `.so`、镜像源、确定性 tar.xz、SHA-256、manifest、`RUNTIME_LAYERS`。
- Ubuntu 包通过已 `gpgv` 验签的 InRelease 取 main **和 universe** 索引并递归解析，锁文件记录确定版本与哈希。预装 `tzdata ca-certificates git python3 python3-pip python3-venv ripgrep curl jq unzip openssh-client`（60 个包）；只保留 Ubuntu 自带 Python，不叠加第二套 CPython。无 Java/Go/Rust/gcc。
- `manifest.json.launch.argv` 改为 guest 命令：`/usr/local/bin/node /opt/deskone/agent-host/bin/dsh-go-agents.js serve --host 127.0.0.1 --port 0 --data /root/.deskone/agent-host`；`dshVersion` 改 `agentHostVersion`（Kotlin 仍兼容旧字段）。PRoot 前缀、guest `env -i` 环境由 Kotlin `AgentHostLaunch` 统一组装，避免把宿主 proot 命令误当 guest 命令。
- 主机副本 `agent-install.js` 补 `acp:dsh`：`npm install --global @deepseek-ai/dsh@latest`，检测时用 `dsh --version` 给出实际版本；启动仍是上游 `dsh --profile acp`，不打任何补丁。arm64/x86_64 产物均未安装该 npm 包。
- `app/build.gradle.kts.runtimeOut` 指向 `runtime/out`；`runtime/README.md` 写清 x86_64 Linux/Git Bash 构建、产物、`RUNTIME_LAYERS=1`、环境变量与自测入口。构建机实际为 Windows x86_64 + Git Bash（MSYS2，有 gpgv/xz/curl/file/openssl），不是原生 Linux；脚本未在独立原生 Linux 主机复核，这是环境限制。

### B. App 启动 agent-host

- `DshProcess/DshService` 重命名并重写为 `AgentHostProcess/AgentHostService`，旧 `DshChatController`、`DshEngineSession`、`DshSessionApi`、`DshRpc`、`DshMux`、`DshSessionFollower`、`DshTranscript`、旧 `DshModels`、`AppAuthGuest` 等删除；保留 `AgentChannel` 所需能力与工具展示器。`RuntimeController` 精简为安装/启动/停止/重置/诊断，不再有 DSH profile、direct、tawcroot、安全模式或手机 patch overlay。
- 启动前删除旧 `host.json`；就绪优先读 `<dataDir>/host.json`（回环 URL、token、pid、version），读不到再解析 stdout 的 `http://127.0.0.1:<port>/?token=...`。真实健康检查 `GET /dsh-go/v1/agent-host?ping=1` 带 `Authorization: Bearer`，返回 200 才对外 ready。
- **鉴权选择 Bearer**：HTTP 与 WebSocket 都带 `Authorization: Bearer <token>`，不先换 Cookie。保留不生成 Origin 的规则；`DshConnection` 已重写为只做 Bearer/连接，旧 Cookie、RPC、Mux 删除。WebSocket 握手监听转发 `onMessage/onClosing/onClosed/onFailure` 已单测。
- 唯一对话入口是 `AgentChatController`。默认 Agent 为上次使用项；首次无记录是 `NONE`，输入框显示“选择 Agent”，发送时引导去设置，不自动下载。
- 运行时没起来：主聊天页显示“运行时没起来”、具体原因、“重试”“查看日志”；设置→运行引擎列出版本、连接、最后 20 行日志、内存、安装/停止/重置。曾在 MuMu 实测这个错误界面，随后修复了状态事件过期导致的假错误；EngineHost 另以 700ms 状态对齐兜底。
- 旧第一轮 DSH rootfs 与新清单身份不同：安装遇 `RuntimeUpgradeBlocked` 自动保留旧 `/root/workspace`、清理旧 rootfs 重新解包。MuMu 上用真实旧数据验证了迁移成功。

### C. 设置页“模型与 Agent”

- 保持三分区（通用 / 模型与 Agent / 关于）。Agent 列表固定四行 DSH、Claude Code、Codex、Antigravity：显示未安装/安装中（stage、文本、进度条）/已安装版本、登录状态、上次使用标记；行内“下载/更新”、登录（未安装禁用）、“服务商”（DSH 专有入口）。
- 登录弹窗：Codex 显示设备码、复制、系统浏览器打开并每秒轮询状态；Claude Code 与 agy 打开系统浏览器后粘贴码提交；关闭/取消/错误 tail 均有状态。网页用 `Intent.ACTION_VIEW`。DSH 主机无账号登录方式，只走服务商 API Key；agy 不列服务商绑定。
- 按需工具链四行：Java（openjdk-21-jdk-headless）、Go（golang-go）、Rust（rustc/cargo）、C/C++（build-essential），显示检测状态、安装阶段/近似进度/最后一行输出、dpkg `Installed-Size` 汇总占用、下载/卸载/重新检测。由新的 `ToolchainController` 直接以同一 PRoot 进入 rootfs 运行 `apt-get`，不经过 agent-host，也不修改 `TerminalController` 的 30 秒超时。
- **主机限制**：上游没有卸载这四个 Agent 或退出它们登录的 op（logout 只支持 acp:pi），所以不显示虚假“卸载”，已登录时“登出”显示为禁用。DSH 经 npm 真实下载，其余三家真实登录需有账号的真机继续验。

### D. 服务商管理

- `ProviderController` 把主机 `channels` 与本地非敏感元数据合并；列表有状态点（可用为绿）、“自定义”标签、协议/地址、模型数、绑定 Agent、密钥掩码尾号、编辑/删除。顶部添加服务商。
- 编辑页：模板（DeepSeek/OpenAI/Anthropic/Gemini，可改）；名称、四种协议、Base URL；已有密钥只显示 `••••••••尾号`，可修改/删除，不回填明文；“获取可用模型”并合并保自定义；“已自定义/来自模板 · 恢复默认”；每个模型 ID、显示名、上下文、最大输出、文本/图片、推理开关、档位下拉（off/minimal/low/medium/high/xhigh/max）+ API 参数值、增删档位、增删模型；测试连接显示 HTTP/延迟/模型数或接口原文错误；绑定 Claude Code/Codex/DSH；取消/保存。
- 保存走 `channel-save`（`transport=gateway`），列表 `channels`，模型发现 `channel-models`，测试 `channel-test`，绑定 `channel-use`，删除 `channel-remove`。模板 DeepSeek：`https://api.deepseek.com/anthropic`，Anthropic 协议；`deepseek-flash` 支持图片，`deepseek-v4-pro` 不支持；思考模板仅 `off`（API 参数 `disabled`）与 `high`（`enabled`）两档，均可编辑。
- **主机副本的必要增强**（未改子模块）：`ACP_BOUND_BUILTIN` 加 `acp:dsh`，gateway slug `dsh`，`acp-env` 把网关回环 token/地址注入 DSH ACP 环境（真实 Key 不进子进程）；`hub.js` 的 DSH ACP spec 读取渠道绑定；`clearKey` 从 commands 白名单到 channels 实现布尔校验、删除 scoped/legacy 凭据并解绑。原生 Node 实测了 `list → channel-save → channel-use acp:dsh → channel-save clearKey → channel-remove`，回复不含明文 Key，clear 后 `hasKey:false`、`uses:[]`、bindings 为空。DSH 模型实际路由可由它理解的变量生效情况仍需真实 DSH 下载后验证。
- **密钥暂存**：`SecretStore` 只接受 AndroidKeyStore AES-GCM 加密，密钥库不可用不再降级明文；`ProviderJson` 持久化元数据不含 Key；运行时未起时暂存记录标“已暂存，运行时启动后会自动保存”，Key 只在加密 vault。运行时恢复自动调用 `channel-save`、应用绑定，成功后删暂存；失败保留。纯逻辑 `PendingProviderSync` 单测覆盖写后读回、发送含 Key、失败保留、成功后删除。

### E. 输入框与发图片

- 权限模式下拉完全来自当前会话 `capabilities.modes`，切 Agent 后由该会话重新 attach/capabilities 驱动；选择调用 `mode`。思考强度优先来自当前服务商模型的声明档位（显示档位与 API 参数值），否则回落会话 `capabilities.efforts`，选择调用 `effort`。模型下拉同样来自 capabilities；未绑定模型时显示主机上报的模型标签。
- “+”菜单：引用文件、选择图片（系统 Photo Picker `PickVisualMedia`）、粘贴图片；支持硬件 Ctrl+V（剪贴板含图片时优先消费，否则正常粘贴文字）和平板分屏拖入（`dragAndDropTarget` 读取 ClipData URI）。拍照是可选未实现。
- 图片统一 `ImageCompressor`：EXIF 方向校正、2 的幂采样、长边 ≤2048、等比缩放、白底 JPEG、质量/尺寸递降；目标字节 `min(5MB, 主机 maxImageBytes)`，主机当前硬上限 2MiB，故默认更小；发送使用既有 `AgentInputImage(mediaType, base64, name)`。支持多选排队、缩略图/移除、张数按主机限制（缺省上限 4）、处理中禁发。
- 视觉判断 `VisualPolicy`：当前生效服务商模型 `supportsImage` 优先；官方账号已登录且无 API 渠道时 Anthropic/OpenAI/Google 默认支持；最后才回落到会话 `images`。DeepSeek flash/ v4-pro 单测。当前模型不支持时“+”图片两项置灰并显示“当前模型不支持图片”；若已有暂存图，发送按钮禁用并提示先移除。

### F. 毛玻璃

- `DeskGlass` 对齐 MusicOne Mio：26dp 模糊、28dp 圆角、深色容器 0.76/浅色 0.74（均在 0.72–0.78）、1dp onSurface（`textPrimary`）12% 描边；API 31+ `RenderEffect(BlurEffect)`，API 26–30 或未获名额退化为略高不透明度纯色（深 .91/浅 .89）。`DeskGlassDefaultsTest` 锁定参数范围。
- 接入：侧栏（停靠与抽屉）、`PopupCard` 的 Agent/模型/思考强度/权限模式/侧栏菜单/+ 菜单、输入框、设置弹窗、登录弹窗、重命名弹窗；消息正文/气泡未用。设置弹窗打开时底层侧栏/输入框自动退出实时模糊，避免叠加。
- API 31+ 抽屉侧栏打开时对真正底层工作区做 `RenderEffect` 模糊；Compose Dialog 用 API31 `setBackgroundBlurRadius(26dp)` + `FLAG_BLUR_BEHIND` 对窗口后方模糊。`DeskGlass` 内部用 RenderEffect 模糊柔和底色层以保持通透层次；停靠侧栏和输入框不是把任意底层像素截屏模糊，这属于视觉实现取舍。全局 `GlassBlurBudget` 按优先级最多允许 2 个实时模糊名额（系统窗口模糊也占名额）；滚动列表项目不单独玻璃或模糊。
- 动画沿用既有 `deskTween`/临界阻尼，不新增任何回弹。MuMu API35 上实际截图检查了浅色主界面/设置、深色主界面/设置/模型与 Agent/服务商编辑，层次与对比度正常；API26–30 退化只做了代码与参数验证，没有老 API 实机/模拟器。

## 2. 体积（arm64-v8a）

最终 arm64 运行时版本 `r2-agenthost0.1.0-node24.22.3-ubuntu24.04.5-5e075afaac62`，rootfs `73,767,504` 字节（70.35 MiB），SHA-256 `fe9f8e0901eada38d943ef93f231bbbee6bbe71de4475dcf121a86fd4236c1a6`；解包文件 368,606,709 字节（351.53 MiB），8523 文件。889 个 ELF 全部目标架构，0 warnings。

| 部分 | 未压缩字节 | MiB | 说明 |
| --- | ---: | ---: | --- |
| Ubuntu Base | 91,778,458 | 87.53 | 含基础系统与裁剪后的版权/状态文件 |
| Node.js 24.22.3 | 136,417,604 | 130.10 | `/opt/node`，打包时置零 Node DWARF（原文件在 out/debug 不打包） |
| Python（Ubuntu 包） | 35,588,386 | 33.94 | python3.12、stdlib、pip、setuptools、wheel、venv 等 15 个 python*/libpython* 包的文件字节 |
| agent-host | 2,147,738 | 2.05 | `runtime/agent-host` 副本，包含许可 |
| 其他预装 Ubuntu 包 | 102,672,390 | 97.92 | extra deb 总计 138,260,776 减 Python 部分；含 git/ssh/curl/ripgrep 及依赖 |
| 覆盖层 | 2,133 | 0.002 | hosts/resolv/npmrc/profile 等 |
| 合计（文件） | 368,606,709 | 351.53 | 加目录等元数据后的 tar 统计见 manifest |

jniLibs：libproot.so 295,928；libproot-loader.so 18,136；libtalloc.so 33,592；libandroid-shmem.so 14,432 字节。最终导出的 arm64 调试 APK：`0.0.1-冰美式.apk`，**95,721,598 字节（91.29 MiB）**，SHA-256 `c37767a006a11fdb15304a50c433e0bcd2d15705ce1246dc1e7037424603fab5`。x86_64 运行时约 78.0MB 压缩（74.4 MiB archive），对应调试 APK 约 100MB，仅用于 MuMu 验证，不导出为发布包。

## 3. 实际验证记录

- `.\gradlew.bat :app:assembleDebug` 最终通过；`.\gradlew.bat :app:testDebugUnitTest` **55 tests / 14 suites，0 failures，0 errors**。新增/覆盖：host.json/stdout token/非法回环拒绝、Bearer 与不生成 Origin、manifest 新/旧版本字段与 launch.argv 组装、提供商必填/重名/URL/Key ASCII/模型数值/推理档、模板图片与档位、channel payload 不含元数据密钥、视觉判断、加密 vault 抽象上的暂存/失败保留/成功推送删除、工具链包映射与状态解析、DeskGlass 参数、长边采样。实际 AndroidKeyStore 加解密需设备（此轮 UI 未输入真实 Key）。
- `bash -n runtime/build-runtime.sh` 通过；主机无 shellcheck；修改的 host JS 全部 `node --check` 通过；Node 导入断言 `installationOf('acp:dsh')` 与 `resolveAcpChannelEnv` 通过。Git Bash 中实际完整构建 arm64 与 x86_64，生成 `runtime/out/arm64-v8a/assets/runtime/manifest.json` 与 x86_64 manifest；`RUNTIME_LAYERS=1` 代码路径保留但本轮最终产物用默认单层，未单独验收分层包。
- MuMu 模拟器（开启的 `127.0.0.1:7555`，Android 15/API35，x86_64，1848×2960 横屏应用）安装 x86_64 调试包；自动迁移旧 rootfs 成功后 host.json `version=0.1.0`、`program=/opt/node/bin/node`。通过 `adb forward` + Bearer 请求健康检查 **HTTP 200**，WebSocket 首帧 **`{"op":"ready","v":1}`**，`list` 返回含 `acp:dsh` 的 8 个后端且 DSH `installed:false`；日志启动 token 行实际显示 `?token=•••`。随后在 MuMu 上以同一 PRoot 进入最终 x86_64 rootfs 执行命令：Node v24.22.3、agent-host `--version` 0.1.0、git 2.43.0、Python 3.12.3、pip 24.0、`venv=ok`、ripgrep 14.1.0、curl 8.5.0、jq 1.7、UnZip 6.00、OpenSSH 9.6p1；循环检查 java/go/rustc/gcc/g++/clang/cc 均不存在。
- UI 在 MuMu 上截图检查：浅色与深色主界面、设置通用、模型与 Agent 四行 + 工具链最终显示“未安装”、服务商空列表、DeepSeek 编辑器预填。补验了运行时错误横幅与恢复后无错误横幅、Agent 列表加载。没有点击真实付费服务商测试、没有真正安装四个 Agent、没有执行工具链实际 apt 下载/卸载、没有实际相册/拖放/发送图片（均需真机/账号继续）。

## 4. 验收清单逐条

### 编译与测试

| 项 | 结果 | 说明 |
| --- | --- | --- |
| 分支基于 PR2，其他分支无新提交 | 通过 | `deepseek/agent-host` 基于 `9b018a4`，含 6 个阶段提交与本收尾提交，未推送；master/dsh-engine/claude 指针未变 |
| `:app:assembleDebug` | 通过 | 最终 arm64 APK 已构建导出 |
| `:app:testDebugUnitTest` 全绿且新增覆盖 | 通过 | 55/55；AndroidKeyStore 真机加解密另列需真机 |
| `runtime/build-runtime.sh` 在 x86_64 Linux 跑完生成 arm64 manifest | 未按原条件验证（需 Linux 补验） | x86_64 Windows Git Bash 实际跑通并生成；本会话没有原生 Linux 主机 |

### 禁止事项 / grep

| 项 | 结果 | 说明 |
| --- | --- | --- |
| grep `dsh web\|DshChatController\|DshEngineSession\|DshSessionApi\|install_dsh\|install_bridge` | 通过 | 最后三处上游 host lib/dsh.js 注释字面量已改写，最终重跑无结果 |
| 安装包/运行时没有实际 DSH、旧桥、patches | 通过 | tar 中无 `node_modules/@deepseek-ai/dsh`、bridge、patches、opt/dsh；`@deepseek-ai/dsh` 字符串仅作为 host 按需安装器目标/提示存在，并非已安装包 |
| 无新增系统提示词 | 通过 | grep 四组词无结果；旧 ChatCoordinator/LocalToolExecutor 不存在；未改写用户输入 |
| 受保护文件 diff 为空；无新 CI | 通过 | DeskOneApplication、CdpLoopbackProxy、TerminalController、res/xml diff 为空；.github 无变更 |
| 无新增字体 | 通过 | diff/跟踪均无字体 |
| 日志/明文无 API Key | 通过 | 主机 channel-save 回复不含明文；App 偏好只有非敏感 meta；vault 加密；启动 token 真实日志脱敏；代码审计 ProviderController/Toolchain 不 note Key |

### 运行时

| 项 | 结果 | 说明 |
| --- | --- | --- |
| 镜像能运行 git/python/pip/venv/rg/curl/jq/unzip/ssh/node | 通过（x86_64 实测） | MuMu PRoot 内实际输出版本；arm64 同一配方已构建，未在 arm64 设备执行 |
| 镜像无 Java/Go/Rust/gcc | 通过 | MuMu rootfs 实际 command -v 检查均无；最终 tar 包清单无这些包 |
| App 启动后 host 起来，ping 200，ready | 需真机验证（arm64） | x86_64 MuMu 实际 ping 200 且 ready 首帧通过；arm64 真机未测，不声称通过 |
| 运行时没起来有原因、重试、日志 | 通过 | MuMu 实际看到该横幅及运行引擎诊断，后续假状态已修 |
| 报告给 APK 与各部分大小 | 通过 | 见第 2 节 |

### Agent 下载与登录

| 项 | 结果 | 说明 |
| --- | --- | --- |
| 四个 Agent 各一行，状态/版本/登录 | 通过 | MuMu 截图四行；版本从 host 检测返回 |
| 下载有进度并变已安装；DSH npm latest + ACP 运行 | 需真机验证 | install-progress 解析/进度条与 acp:dsh 映射已实现并 Node 单测；未真实下载账号验证 |
| Codex 设备码、Claude/agy 粘贴码从设置手动打开，网页系统浏览器 | 需真机验证 | 弹窗、轮询、粘贴提交、Intent.ACTION_VIEW 已实现；无可登录账号，未完成真实登录 |
| agy 无服务商入口 | 通过 | bindableTargets 只有 claude/codex/acp:dsh，UI 明示 |
| 四工具链按需下载/卸载/显示空间 | 需真机验证 | 列表、检测状态、空间统计脚本、下载/卸载命令均实现，MuMu 实测未安装；真实 apt 安装在真机/模拟器补验 |

### 服务商

| 项 | 结果 | 说明 |
| --- | --- | --- |
| 列表状态点/编辑/删除/添加 | 部分通过（端到端需真机） | MuMu 只打开列表与添加页；保存/删除协议由原生 host e2e 与单测验证，UI 提交与刷新未实际操作 |
| 编辑字段齐全 | 通过（实现/单测） | 代码逐项实现，模板顶/基础信息/密钥截图可见；模型卡片/档位/绑定/测试/保存代码与 payload 单测 |
| channels/channel-save/channel-models/channel-test | 部分通过（真实 Key 结果需真机） | 控制器/通道按此发送；host 原生 WS 实测 save/use/clear/remove，models/test 只有真实接口封装与错误解析，未用真实 Key 取得结果 |
| DeepSeek 模板 URL/协议/flash 图片/v4-pro 不支持 | 通过（单测/界面） | 单测与 MuMu 编辑器截图；真实 Anthropic 兼容接口结果未验 |
| 运行时未起暂存加密并自动推送清除 | 需真机验证（逻辑通过） | 纯逻辑 vault/pusher 单测通过；此轮 UI 未在停主机情况下输入真实 Key，AndroidKeyStore 真机流程需补验 |

### 输入框与图片

| 项 | 结果 | 说明 |
| --- | --- | --- |
| 权限模式来自当前 Agent caps，切 Agent 变化，选择调用 mode | 需真机验证（逻辑/接线已通过） | capabilities 解析与下拉实现；未在真实已安装 Agent 会话看到各家真实列表 |
| 思考强度来自模型档位，调用 effort | 需真机验证（逻辑/接线已通过） | 模型 tiers 优先，账号回落 caps；真实会话切换需真机 |
| 相册选图、粘贴、拖入并压缩发送 | 需真机验证 | Photo Picker/剪贴板/拖放/发送接线完成，尺寸算法单测；未实际操作用户相册/拖放/模型回执 |
| 不支持图片入口置灰提示；登录官方默认支持 | 需真机验证（规则单测已通过） | VisualPolicy 单测 DeepSeek 两模型/官方登录/会话回落；实际发送限制接线，未在真实会话检查 UI |

### 毛玻璃与观感

| 项 | 结果 | 说明 |
| --- | --- | --- |
| DeskGlass API31 模糊、26–30 纯色、参数符合 | 通过（API31 实测；26–30 代码验证） | 26dp/28dp/.74-.76/12% 单测；MuMu API35 实际玻璃效果；老 API 未实机 |
| 侧栏、弹出菜单、输入框、设置/登录弹窗玻璃；正文不用 | 部分通过（弹出菜单/登录需真机） | MuMu 截图确认侧栏/输入框/设置弹窗/服务商编辑；登录/弹出菜单复用同一 PopupCard/DeskGlass，仅代码核对 |
| 深浅色检查、最多两层实时、无回弹 | 通过（含实现限制） | MuMu 深浅截图；预算按优先级硬限 2，列表不玻璃；动画沿用 PR2 deskTween；内部环境色层模糊与真实背景层范围见 F 节说明 |

### 文档

| 项 | 结果 | 说明 |
| --- | --- | --- |
| runtime/README 构建方法 | 通过 | 已写环境、命令、RUNTIME_LAYERS、产物、自测 |
| NOTICE/README 致谢来源与 commit | 通过 | THIRD_PARTY_NOTICES 与 README、UPSTREAM 均写明 dsh-go 5f65097/AGPL |
| docs/round2-report.md 完整逐条 | 部分通过（收尾待提交） | 本文件已由子代理审查，按建议修整后随收尾提交归档 |

## 5. 未完成、限制与风险

1. **DSH 在 PRoot 的真实运行未验**：arm64/x86_64 打包均没有 DSH（host list 实际 `installed:false`），本轮条件不下载真实 npm 包，所以没有观察到失败日志，也没有证据说它一定能跑。若后续真机下载 `@deepseek-ai/dsh@latest` 后出现 ENOENT/路径、文件系统、子进程或进程启动失败，先收集 `dsh --version`、ACP 启动 stderr 与 `/root/.deskone/agent-host/logs/agent-host.log`，再人工决定是否需要上游补丁；本轮不回打旧补丁，也不预设候选。
2. **DeepSeek Anthropic 兼容名**：`deepseek-flash`、`deepseek-v4-pro` 是模板预填；真实接口可能对非 `claude` 开头未知模型返回 400。`channel-test` 与模型发现都会把主机回复的错误原文显示在编辑页；未用真实 Key 调用，需真机确认。
3. **账号/下载/工具链/图片端到端**：需要真机与真实网络/账号/相册；本轮只做到协议单测、host 原生 WS 实测和 MuMu UI 开启，不把未执行项写成已通过。
4. **arm64 真机与原生 Linux**：MuMu 是 x86_64，仅能证明同配方/同代码在 Android PRoot 可跑。arm64 release APK 需平板自测；原生 Linux 上 RUNTIME_LAYERS=1 分层包未本轮实跑。
5. **主机能力边界**：四家 Agent 的卸载/登出、DSH 账号登录不由上游 agent-host 提供；UI 诚实隐藏/禁用。需卸载 Agent 时可在终端删除其 CLI；本轮没有扩展凭据删除/登出以免越界。
6. **毛玻璃实现范围**：API31 抽屉遮罩层/系统 Dialog 后方是真实背景模糊；停靠面板内部是 RenderEffect 模糊的环境底色层，不是实时截取背后任意像素。API26–30 仅纯色退化，未实机检查色彩细节。
7. **旧数据迁移**：只保留旧 `/root/workspace` 到新 runtime，旧 Ubuntu/DSH 系统包与 `/root/.dsh` 等旧家庭目录不迁移；这是跨运行时身份切换的保守选择，已在真机模拟旧数据验证可自动恢复。
