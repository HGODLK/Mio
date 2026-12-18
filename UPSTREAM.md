# 上游代码对应表

上游：`https://github.com/ccch1mneyyy/dsh-go`，固定提交 `5f65097`；子模块 `third_party/dsh-go` 仅作参考，不再作为运行时构建输入，也不改其文件。旧 DSH 专属的 RPC、Mux、follow、会话 API、转录和旧聊天控制器在本轮已删除。

| DeskOne 文件/目录 | 上游来源 @5f65097 | 本轮处理 |
| --- | --- | --- |
| `runtime/agent-host/` | `runtime/agent-host/` | 整目录复制；补 `acp:dsh` 按需安装、ACP 渠道绑定、`clearKey`，保留原 AGPL 许可 |
| `runtime/build-runtime.sh`、`runtime/lib/rtbuild.py` | `runtime/build-runtime.sh`、`runtime/lib/rtbuild.py` | 精简改写：Ubuntu Base/Node/Ubuntu 官方包/agent-host；去 DSH、桥、pnpm、补丁；支持 main+universe |
| `dsh/DshConnection.kt`、`DshClient.kt` | 上游客户端鉴权与连接层 | 精简为 agent-host 的 Bearer HTTP/WebSocket，不生成 Origin |
| `dsh/AgentChannel.kt`、`AgentBackends.kt` | `packages/dsh_client/lib/src/agent_backends_api.dart`、`agent_host_ops.dart` | 保留并补 `channel-models` 与通用 `channel-test` |
| `dsh/AgentTranscript.kt`、`ToolPresentation.kt`、`AgentEventModels.kt` | `packages/dsh_client/lib/src/agent_transcript.dart`、`transcript.dart`、`tool_view.dart` | 外部 Agent 事件折叠与工具展示；旧 `DshTranscript` 已移除 |
| `engine/runtime/AgentHostProcess.kt`、`AgentHostLaunch.kt`、`AgentHostEndpoint.kt` | `app/android/.../DshProcess.kt` 与 PRoot 启动模板 | 重写为只运行 `manifest.launch.argv`，host.json 优先并由 stdout 回落，Bearer 健康检查 200 才就绪 |
| `engine/runtime/AgentHostService.kt`、`RuntimeController.kt`、`RuntimeManifest.kt` | 上游 Android 运行时宿主 | 精简为安装/启动/停止/诊断；`agentHostVersion` 优先并兼容旧 `dshVersion`；清理旧运行时不兼容清单 |
| `engine/runtime/` 其余保留文件 | 上游 Android 宿主、解包与后台资源辅助 | 保留解包/升级基础与后台辅助；删除 DSH web overlay、手机控制 patch、direct/tawc 启动入口 |
| `state/AgentChatController.kt` | `packages/dsh_client` 外部 Agent 控制器 | 唯一会话状态入口；增加模型/模式/effort、图片、手动登录轮询、安装进度 |
| `state/ProviderModels.kt`、`ProviderController.kt`、`ui/settings/Provider*.kt` | 交互参考 `app/lib/ui/providers/` | DeskOne 原生 Compose 实现；不照搬样式，不保存明文 Key |
| `ui/components/DeskGlass.kt` | 参考 MusicOne（HGODLK/musicss）Mio 毛玻璃参数 | 独立 Compose 组件、两层实时模糊预算、API 26–30 纯色退化 |

上游版权归属与许可详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。