# 上游代码对应表

上游仓库：`https://github.com/ccch1mneyyy/dsh-go`，固定在提交 `5f65097`（子模块 `third_party/dsh-go`）。

| DeskOne 文件 | 上游路径 @5f65097 | 说明 |
|---|---|---|
| `third_party/dsh-go` | 上游仓库子模块 | 运行时脚本、补丁、桥与外部 Agent 原样沿用 |
| `app/src/main/java/com/deskone/engine/runtime/AndroidBackgroundProtection.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/AndroidBackgroundProtection.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/AndroidBackgroundResources.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/AndroidBackgroundResources.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/AndroidGroupNames.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/AndroidGroupNames.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/AppAuthGuest.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/AppAuthGuest.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/AssetSeekableInputStream.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/AssetSeekableInputStream.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/CrashClassifier.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/CrashClassifier.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/DirectLaunch.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/DirectLaunch.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/DnsConfigLog.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/DnsConfigLog.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/DshProcess.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/DshProcess.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/DshService.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/DshService.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/EngineUpgrade.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/EngineUpgrade.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/GuestSetup.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/GuestSetup.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/InstallAlert.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/InstallAlert.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/L2sMigration.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/L2sMigration.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/LastKnownGood.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/LastKnownGood.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/LaunchDiagnostics.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/LaunchDiagnostics.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/LaunchStart.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/LaunchStart.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/LogRedactor.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/LogRedactor.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/NetworkAccess.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/NetworkAccess.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/ParallelXZInputStream.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/ParallelXZInputStream.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/PhoneStorage.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/PhoneStorage.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/ProfilePatchMigration.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/ProfilePatchMigration.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/ProotTempFiles.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/ProotTempFiles.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeController.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeController.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeInstaller.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeInstaller.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeLogs.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeLogs.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeManifest.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeManifest.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeProcessOwnership.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeProcessOwnership.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeRecoveryGate.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeRecoveryGate.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeServiceRecovery.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeServiceRecovery.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/RuntimeUpgradeCompatibility.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/RuntimeUpgradeCompatibility.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/SafeMode.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/SafeMode.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/StartupTimeline.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/StartupTimeline.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/TarExtractor.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/TarExtractor.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/TawcrootLaunch.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/TawcrootLaunch.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/TawcrootLinks.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/TawcrootLinks.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/runtime/VendorSettings.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/runtime/VendorSettings.kt` | 运行时宿主移植，按 DeskOne 包名与最小依赖适配 |
| `app/src/main/java/com/deskone/engine/files/GuestFiles.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/files/GuestFiles.kt` | rootfs 路径解析 |
| `app/src/main/java/com/deskone/engine/performance/DevicePerformance.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/performance/DevicePerformance.kt` | 设备性能策略 |
| `app/src/main/java/com/deskone/engine/performance/PerformancePolicy.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/performance/PerformancePolicy.kt` | 设备性能策略 |
| `app/src/main/java/com/deskone/engine/performance/PerformanceRules.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/performance/PerformanceRules.kt` | 设备性能策略 |
| `app/src/main/java/com/deskone/engine/performance/ThermalPolicy.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/performance/ThermalPolicy.kt` | 设备性能策略 |
| `app/src/main/java/com/deskone/engine/phone/PhoneControl.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/PhoneControl.kt` | 仅保留永远关闭的空实现 |
| `app/src/main/java/com/deskone/engine/phone/PhoneGuest.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/PhoneGuest.kt` | 不生成 overlay |
| `app/src/main/java/com/deskone/engine/phone/PhoneNotificationMarker.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/phone/PhoneNotificationMarker.kt` | 通知文字空适配 |
| `app/src/main/java/com/deskone/engine/files/saf/RootMaintenanceActiveException.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/files/saf/SafShareState.kt` | 运行时状态读取所用的异常（从该文件拆出） |
| `app/src/main/java/com/deskone/engine/files/saf/SafSharePrefs.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/files/saf/SafSharePrefs.kt` | 第一版不提供 SAF 文档共享，只保留最小状态接口 |
| `app/src/main/java/com/deskone/engine/i18n/AppStrings.kt` | `app/android/app/src/main/kotlin/io/github/ccch1mneyyy/dsh_app/i18n/AppStrings.kt` | DeskOne 简体中文资源适配 |

## 客户端协议（Kotlin 重写）

| DeskOne 文件 | 上游路径 @5f65097 | 说明 |
|---|---|---|
| `app/src/main/java/com/deskone/dsh/DshConnection.kt` | `packages/dsh_client/lib/src/connection.dart`、`packages/dsh_client/lib/src/carrier.dart` | 连接与鉴权：登录换 cookie、Host/Cookie 头、401 用当前 token 重登 |
| `app/src/main/java/com/deskone/dsh/DshRpc.kt` | `packages/dsh_client/lib/src/rpc.dart`、`packages/dsh_client/lib/src/rpc_envelope.dart` | 一元 RPC 信封、rpcId 校验、错误映射 |
| `app/src/main/java/com/deskone/dsh/DshMux.kt` | `packages/dsh_client/lib/src/mux.dart` | mux 流、`$events` ready 握手、重连退避与代次 |
| `app/src/main/java/com/deskone/dsh/DshModels.kt` | `packages/dsh_client/lib/src/models.dart` | 会话日志事件、宿主事件、审批与提问模型 |
| `app/src/main/java/com/deskone/dsh/DshSessionApi.kt` | `packages/dsh_client/lib/src/session_api.dart`、`packages/dsh_client/lib/src/providers_api.dart` | 会话、模型、凭据、工作区、提问 API |
| `app/src/main/java/com/deskone/dsh/DshSessionFollower.kt` | `packages/dsh_client/lib/src/session_api.dart`（follow） | follow 快照优先、seq 去重、`session/page` 补洞 |
| `app/src/main/java/com/deskone/dsh/DshTranscript.kt` | `packages/dsh_client/lib/src/transcript.dart` | 对话记录折叠与 DSH 工具名映射 |
| `app/src/main/java/com/deskone/dsh/AgentBackends.kt` | `packages/dsh_client/lib/src/agent_backends_api.dart`、`packages/dsh_client/lib/src/agent_host_ops.dart` | 外部 Agent 的 HTTP 路由与模型 |
| `app/src/main/java/com/deskone/dsh/AgentChannel.kt` | `packages/dsh_client/lib/src/agent_backends_api.dart`（AgentChannel） | 外部 Agent 通道：`{id, op}` 一对一回复与推送；不接蜂巢数组帧 |
| `app/src/main/java/com/deskone/dsh/AgentTranscript.kt` | `packages/dsh_client/lib/src/agent_transcript.dart` | 外部 Agent 事件折叠与工具名统一 |
