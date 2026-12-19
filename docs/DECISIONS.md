# DeskOne 设计决定

## 第二轮（独立 Agent 主机）

- DeskOne 是 dsh-go（固定 `5f65097`）的 Compose 二次开发版；`deepseek/agent-host` 起于 `claude/codex-style-ui`，只把自己的改动提交在该分支。`third_party/dsh-go` 只作上游参考，不改子模块。
- 不向模型注入任何 DeskOne 系统提示词、工具说明或 AGENTS.md；不移植自研工具循环、手机控制、语音和伙伴。Agent 主机原样转发用户输入。
- 安装包不预装 DSH、旧桥、pnpm、补丁、Java/Go/Rust/编译器。`runtime/` 只构建 Ubuntu 24.04.5 + Node 24.22.3 + Ubuntu 官方 main/universe 用户工具 + 独立 `agent-host`（AGPL 原件复制）。工具链按需在同一个 rootfs 内 `apt-get`。
- 模型渠道统一用 agent-host 的 `channels` 系列，`transport=gateway`，Claude Code/Codex/DSH 可绑定，agy 只账号登录。上游不支持 DSH 绑定、清空密钥或删除这些 Agent，故在 DeskOne 副本中补 `acp:dsh` ACP 绑定和 `clearKey`；不自造后端。
- 服务商 Key 最终归 agent-host 凭据库。App 只存非敏感元数据；运行时未起来时用 AndroidKeyStore AES-GCM 暂存完整待保存 Key（密钥库不可用不降级明文），主机确认 `channel-save` 成功后删除。本机偏好和日志不存明文 Key。
- App 与主机所有 HTTP/WS 只用 `Authorization: Bearer <token>`，不生成 Origin。token 优先读 `<dataDir>/host.json`，读不到由 stdout 启动 URL 解析；日志只显示脱敏后的启动行。`ping=1` 返回 200 才算就绪。
- 启动前删旧 `host.json`；以 PRoot 运行 manifest 的 guest `launch.argv`（不是完整 proot 命令），设置 `DSH_GO_GATEWAY_HOST=127.0.0.1` 和 `DSH_GO_RUNTIME_ROOT` 手机沙箱标记。停止先向 host.json 的 Node pid 发 SIGTERM。
- 从第一轮 DSH 运行时升级到独立主机不是引擎内升级：`runtime_upgrade_blocked` 时保留旧 `/root/workspace`，清旧 rootfs 重新解包；旧 DSH 系统包不保留。
- 对话只有一个入口 `AgentChatController`；Host 拥有会话，断线只重新 attach 不重发，提交结果未知保持“未知”。默认 Agent 是上次用过的，首次为空时显示选择引导。
- 会话权限模式/模型/思考强度来自会话 `capabilities`；有服务商模型配置时思考档位以模型声明的 tiers 为准。图片支持：已绑定模型按 `supportsImage`，官方账号登录默认支持，再回落到会话 `images`；不支持时入口置灰且已有图片不可发送。
- 图片选图用系统 Photo Picker，另支持剪贴板（+ 菜单及 Ctrl+V）和分屏拖入；统一 EXIF 校正、长边 2048、目标字节取 `min(5MB, 主机上限)`（当前主机硬上限 2MiB）。
- `DeskGlass` 参数取 MusicOne Mio：26dp 模糊、28dp 圆角、容器 72–78% 透明度、onSurface 12% 的 1dp 描边。API31+ RenderEffect/系统窗口后方模糊，26–30 退化纯色。高优先级弹窗占名额，全局预算最多两层实时模糊；滚动列表项不单独使用玻璃。
- WebView 调试、CDP 9222、终端 30 秒超时、`res/xml` 明文配置均不改；不新增 CI、字体、遥测或后端。

## 第三轮（平板体验与工作台补全）

- 助手消息的思考、正文和工具块由 `ChatMessage.blocks` 以稳定 ID 持久化并保留事件顺序，允许交错；审批、提问和错误仍用独立字段展示。旧记录缺少 blocks 时按“思考 → 工具 → 正文”兼容迁移，不因迁移删除旧会话。
- 发送采用本地乐观用户消息，以 `clientMessageId` 与主机 `user.message` 合并；失败或未知状态不自动重发，由用户显式再次提交。运行状态按会话隔离，同一会话在提交/运行期间拒绝重复发送。
- 普通菜单、设置、登录、重命名与工作区管理使用普通实色 Surface 和适当遮罩，不使用实时背景模糊；侧栏与输入框保留既有 DeskGlass 视觉。弹层与设置/登录使用可中断进出动画，重量级工作台页签不同时挂载两套页面。
- Markdown 采用 CommonMark Java 及官方 GFM 表格、删除线、任务列表、自动链接扩展；解析在后台运行并缓存已完成消息，流式更新合并到约 36ms；不创建 WebView、不执行 HTML/JS。数学公式为轻量 Unicode 展示，复杂公式不是完整 LaTeX 排版。
- 工作区默认映射 rootfs 的 `/root/workspace`；SAF 外部目录采用 rootfs 内 `/root/workspaces/<id>` 真实工作副本，不把 `content://` 当 Linux 路径。同步以 SHA-256 基线做增量双向同步；源目录离线/撤销授权不推断删除，双方修改保留源版本冲突副本并要求用户选择，移除记录不删除源目录或未同步副本。`.git` 与依赖/构建目录不参与同步，外部 Git 元数据需另行处理。
- Office/文档工作台增加 PPTX 真实幻灯片解析（尺寸、幻灯片自身纯色背景、文本/基础形状、图片、翻页/缩略图/全屏）、Android `PdfRenderer` 当前页按需渲染、XLSX 列宽/合并单元格及可见行按需渲染、DOCX 标题/加粗斜体/列表标记/表格/内嵌图片与独立图片预览。复杂动画、SmartArt、图表、嵌入对象、母版/版式继承和完整字体样式不在还原范围，界面标明预览边界；旧版 doc/xls/ppt 需经“分屏精修”手动交给外部 Office 应用。所有解析在 IO 调度器执行，切换文件后旧请求结果不会覆盖新选择，不用于线上预览服务。
- 文件交付卡片只展示经当前工作区安全路径校验且实际存在的文件；工具成功写入/编辑路径与正文有效本地路径去重后显示，缺失时显示不可用提示，不生成虚假成功卡片。
- 工作区文件树按单层目录按需加载，启动时只读根目录，展开或从跳转定位到子目录时才读取该层；刷新后重载已展开目录，不再启动即递归扫描整个工作区。
- 会话搜索同时匹配标题与消息正文并显示简短片段；每个会话的未发送输入草稿保存在进程内按会话隔离，切换会话或工作台不丢输入。普通操作弹窗统一复用可中断进出动画的实色 `DeskModalDialog`。

## 第四轮（设置卡片、对话渲染与浏览器截图）

- 设置页每个 Agent 后端与每个按需工具链各占一张独立卡片；每卡至多一个“管理服务商 ›”入口、一个主选中态（“使用中”为静态标签，不是按钮），登录状态在官方账号来源下只出现一次（含只支持账号登录的 Antigravity），设置总览不再重复放“服务商管理”卡片。
- 对话按阶段渲染：阶段由过程块（思考、连续工具组）与其后的汇报正文组成；带过程块的阶段自带折叠头（按思考/工具计数显示“思考与 x 次工具调用”等），独立展开/收起、只统计本阶段；审批、提问、错误卡独立显示、不随折叠。阶段收起的思考/工具不生成 LazyColumn item、不组合；阶段过程与正文首次入场淡入加位移，流式增量不重播。
- 对话不再显示“Agent 正在处理… / 正在等待回复… / 正在提交… / 已受理，等待主机确认”等临时文字；用户消息待主机确认时只在气泡左侧固定槽显示旋转加载圆，失败/未知/中断仍保留文字说明与操作。
- 历史分页：Host `attach` 可选 `limit`/`before` 按完整回合分页并返回 `hasMore`/`nextCursor`，无参数保持整份回放；App 打开/重连只取最新 12 回合，顶部滚动或点击加载更早页并保持锚点。`thread.messages` 仍保留本地全量合并，聊天只渲染主机已加载窗口内消息及本地未确认用户消息与本地错误条；旧/离线线程无窗口状态时照常显示本地全部。
- `AgentTranscript` 按回合与块缓存，未变化回合返回同一 `ChatMessage`/块实例；会话落盘改为 `state/threads/<安全名>-<哈希>.json` 逐线程分片、只写变化线程；旧 `threads.json` 首次加载迁移并改名 `threads.json.migrated` 留备份，坏分片只跳过自身且不被覆盖。
- 审批偏好按后端 + 模型来源持久化：只记录界面确认且非主机代确认的实际模式，或后端原生 `mode.changed`（如 `/permission`）；新会话/重启后恢复最后确认值，当前后端不再支持时本次回退默认但不覆盖旧偏好。Host 过滤旧版 Claude Code 的“跳过权限不会带到新会话”过时提示。
- 浏览器默认 `fit-width` 的 native 缩放取宽高覆盖最大值，保证网页显示区四边贴满（不改分辨率与 CSS 视口，截图像素坐标空间不变）；工具条常驻 `− 百分比 +` 缩放按钮，原分辨率入口与预设缩放弹层保留；窄窗格收起独立入口，点百分比打开同一弹层。
- 内置浏览器 Agent 截图支持可选 `region={x,y,width,height}` 局部矩形（按整张截图采样像素裁剪，默认整张不变），局部截图点击会加回裁剪原点；每次成功截图另存进程内 `BrowserCaptureStore`（按会话、有容量上限、不落盘），统一挂在当前会话最后一条助手消息末尾（尾栏之前）展示缩略图与灯箱。
- 文档/文件工作台按类型预览图片、音频、视频：音视频只记录路径与名称/MIME/大小元信息并流式交给系统 `MediaPlayer`/`VideoView`，不把文件读进内存；离开或切换文件即释放，解码失败给出可读错误与重试。
