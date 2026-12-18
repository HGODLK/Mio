# DeskOne 设计决定

- 2026-12-18：DeskOne 定位为 dsh-go 的 Compose 二次开发版。运行时、引擎补丁、桥和外部 Agent 原样复用上游子模块，客户端协议改用 Kotlin 实现。
- 不向模型注入任何 DeskOne 自写提示词、工具说明或 AGENTS.md。启动运行时不允许写 root/.dsh/AGENTS.md，visualReplies 固定为 false。
- 不移植手机控制、伙伴、酒馆、蜂巢、技能安装和语音；启动参数一律关闭。
- 模型密钥只在 DSH 凭据库中保存，DeskOne 不保存模型 Key。

- 运行时宿主移植时删除 `RuntimePlugin` 的 Flutter 通道层、技能安装（`ManagedSkill*`/`PhoneSkill*`）、语音和搜索 overlay，改用 `com.deskone.engine.EngineHost` 暴露 Kotlin 接口。
- 第一版不实现 SAF 文档提供者；`SafSharePrefs` 只保留运行时启动需要的最小状态读取，文档共享在后续需求另行评估。
- `PhoneControl` 与 `PhoneGuest` 只保留永远关闭的空实现，不申请无障碍、Shizuku、ADB 或位置权限。
- 未打包运行时产物时，`EngineHost` 报告“运行时未打包”，界面不崩溃；运行时安装完成后自动启动。

- session/follow 的每个连接代次都要求首帧快照；`DshSessionFollower` 负责 seq 去重、`session/page` 补洞与断线后重开。mux 层沿用上游语义：断线时终止旧逻辑流，由跟随器在新代次重新打开。
- 流式草稿按 attemptId 独立保存；持久 `assistant/message` 以相同 turn/step 替换草稿，未知事件类型保留但不崩溃。

- 外部 Agent 不接蜂巢：不发送 `link`，也不走 `feed`；`open` / `attach` 一次拿回整份日志，通道里的数组帧（节点之间的蜂巢消息）直接忽略。
- 外部 Agent 的会话属于 Host：断线只重新 `attach` 拿回快照。`submit` 超时/断线等结果未知时保持“未知”并提示用户，不自动重发；只有 Host 明确回复（`ok:false` 或受理回执 `accepted:false`）才显示未受理。
- 外部 Agent 的审批界面沿用 `SafetyGateCard` 的两个按钮（`allow-once` / `reject`）；channel 另外支持 `allow-always`（带 `optionId`），界面暂未开放，作为后续需求。提问回答与拒答走 `question` op 的 `{answers:[..]}` / `null`。
- 上游 `agent_transcript.dart` 的子代理泳道、后台任务、compaction 详情、goal 与费率面板在 DeskOne 现有 `ChatMessage` 模型里没有对应控件，第一版只折叠主对话主线（turn、思考、工具、审批、提问、todo、context、notice）；其余事件类型保留但不崩溃。
- OkHttp 的 `newWebSocket` 只接受 http/https URL（上游 `webSocketUrl` 拼的 `ws://` 会抛错），Kotlin 版直接用 http(s) URL 升级。
- 外部 Agent 会话的 key（`<backendId>/<sessionId>`）存进 `ChatThread.remoteSessionId`，`ChatThread.backend` 只用于显示；attach / resume 时用 key 前缀还原后端 id，避免把非标准 ACP 后端强行映射成枚举项。
