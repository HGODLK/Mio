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