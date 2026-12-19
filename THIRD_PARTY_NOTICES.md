# 第三方声明

## dsh-go（ccch1mneyyy/dsh-go）

DeskOne 是 [ccch1mneyyy/dsh-go](https://github.com/ccch1mneyyy/dsh-go) 的非官方二次开发版，遵循 GNU Affero General Public License v3.0，未使用上游官方名称、Logo 或吉祥物美术资产。

上游固定提交：`5f65097`（`third_party/dsh-go` 仅作参考子模块保留，本仓库不改其中文件）。

从上游复制或改写并保留 AGPL-3.0 许可的部分：

- `runtime/agent-host/`：自 `runtime/agent-host/` 整目录复制，保留原 `LICENSE` 与版权头；DeskOne 增加了 `acp:dsh` 的按需 npm 安装、可绑定的 ACP 渠道与 `clearKey`。
- `runtime/build-runtime.sh`、`runtime/lib/rtbuild.py`：由上游同名运行时构建脚本改写，删除 DSH、旧桥、pnpm 与补丁应用，保留 ELF/deb/rootfs/清单等通用工具；原脚本无显式版权头，许可随上游仓库及子模块内 LICENSE。
- Android 端 `AgentChannel`、`AgentBackends`（含通道操作）、`AgentTranscript`、`RuntimeModels` 与部分运行时宿主辅助代码由上游 Dart/Kotlin 代码移植或改写；保留的文件头注明 `Modified for DeskOne: 从 dsh-go 5f65097 ...`。本轮删除的 DSH 专属 RPC/Mux/会话 follow/旧聊天控制器不再分发。

## 运行时内其他组件

- Ubuntu Base 24.04.5 与 Ubuntu 官方源软件包（含 Python、git、OpenSSH 等）：各自原有许可，版权声明随 rootfs 保留；打包的 `runtime/out/<abi>/assets/runtime/licenses/` 另存 DeskOne、agent-host、proot、talloc、libandroid-shmem 的许可/声明。
- Node.js 24.22.3：MIT 及随发行版包含的第三方许可（位于 rootfs 的 `/opt/node/LICENSE`）。
- Termux PRoot 5.1.107.105、libtalloc 2.5.0、libandroid-shmem 0.7：GPL/LGPL 等各自许可，见运行时许可目录。

未预装 `@deepseek-ai/dsh`、`dsh-go-bridge`、pnpm 或补丁文件；DSH 仅在用户从设置手动下载时由 npm 安装到 rootfs。

## 本轮新增的 Android 端第三方库

- CommonMark Java `0.24.0`（`org.commonmark:commonmark`）及其官方扩展 `commonmark-ext-gfm-tables`、`commonmark-ext-gfm-strikethrough`、`commonmark-ext-task-list-items`、`commonmark-ext-autolink`：BSD-2-Clause，用于 Markdown 块/行内解析；DeskOne 自行实现 Compose 渲染、代码着色、数学 Unicode 展示与工作区本地图片加载。
- AndroidX DocumentFile `1.0.1`：Apache-2.0，用于系统文件选择器（SAF）外部目录的工作副本同步。
- **Termux terminal-emulator / terminal-view（vendored 源码库 `third_party/termux-terminal`）**：来源 [termux/termux-app](https://github.com/termux/termux-app) 标签 `v0.119.0-beta.3`（提交 `e634d8f981f48b6b89202cf0e04533f0889e03b3`）。上游仓库整体为 **GPLv3 only**，其中 `terminal-view` / `terminal-emulator` 使用的 [Terminal Emulator for Android](https://github.com/jackpal/Android-Terminal-Emulator)（jackpal）代码为 **Apache-2.0**；随 `third_party/termux-terminal/` 保留上游 `LICENSE.md` 及 GPL-3.0、Apache-2.0 全文。DeskOne 以 AGPL-3.0 分发，GPLv3/AGPLv3 兼容，Termux 部分继续遵循 GPLv3。仅将两模块源码作为本地 `:third_party:termux-terminal` Android Library 编译（未引入 `termux-shared`、Termux 应用或 JNI 原生库），用于终端模拟器（ANSI/256/TrueColor、回滚缓冲）与渲染、键盘/IME、文本选择；DeskOne 的最小适配（外部 `TerminalIo`、`TerminalSession` 外部会话与输出排空、行高 1.35、行列计算、鼠标拖选）详见 `third_party/termux-terminal/README.md`。此前项目未内置终端模拟器第三方组件。

## 仅测试依赖（不进入 APK）

- `net.sf.kxml:kxml2:2.3.0`：BSD 许可，仅用于 JVM 单元测试的 XmlPullParser 实现；Android 运行时使用系统 XmlPullParser。
