# DeskOne 设计决定

- 2026-12-18：DeskOne 定位为 dsh-go 的 Compose 二次开发版。运行时、引擎补丁、桥和外部 Agent 原样复用上游子模块，客户端协议改用 Kotlin 实现。
- 不向模型注入任何 DeskOne 自写提示词、工具说明或 AGENTS.md。启动运行时不允许写 root/.dsh/AGENTS.md，visualReplies 固定为 false。
- 不移植手机控制、伙伴、酒馆、蜂巢、技能安装和语音；启动参数一律关闭。
- 模型密钥只在 DSH 凭据库中保存，DeskOne 不保存模型 Key。
