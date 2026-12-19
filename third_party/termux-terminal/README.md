# Termux terminal-emulator / terminal-view（DeskOne 本地化源码库）

来源：[termux/termux-app](https://github.com/termux/termux-app)，标签 `v0.119.0-beta.3`，提交 `e634d8f981f48b6b89202cf0e04533f0889e03b3`。

只取两个库模块的源码作为 `:third_party:termux-terminal` 本地 Android Library：

- `terminal-emulator/src/main/java/com/termux/terminal/*.java` → `src/main/java/com/termux/terminal/`
- `terminal-view/src/main/java/com/termux/view/**` 与 `src/main/res/**` → 对应目录

未引入 `termux-shared`、Termux 应用层、JNI C 源码或任何原生库。`JNI.java` 仅作为上游源码保留，DeskOne 的会话全部走外部后端，不会加载 `libtermux.so`。

## 许可证

上游仓库声明为 **GPLv3 only**，并注明 `terminal-view` / `terminal-emulator` 使用的
[Terminal Emulator for Android](https://github.com/jackpal/Android-Terminal-Emulator)（jackpal）代码为 Apache-2.0。
随目录保留上游 `LICENSE.md`，并附 `LICENSE-GPL-3.0.txt`、`LICENSE-APACHE-2.0.txt` 全文。

DeskOne 以 AGPL-3.0 分发；GPLv3 与 AGPLv3 兼容（组合作品整体按 AGPL-3.0 分发，Termux 部分继续遵循 GPLv3）。
再分发时请保留本目录的许可证与声明。

## DeskOne 的修改（最小适配）

原版 `TerminalSession` 会在本机通过 JNI 创建 PTY。DeskOne 的 shell 运行在 PRoot Guest 内，
由 `GuestPty` + Python 桥持有真实 PTY，因此只改 I/O 与尺寸后端，模拟器、渲染、键盘/IME、选择逻辑全部复用上游：

1. **新增 `TerminalIo.java`**：外部 PTY 后端的 `write` / `resize` / `finish` 最小接口。
2. **`TerminalSession.java`**：新增外部会话构造器与 `initializeExternalEmulator` / `appendOutput` /
   `notifyProcessExited`；外部模式下输入、resize、结束与退出通知交给 `TerminalIo` 及 Android 侧；
   进程→模拟器队列扩大到 64KB 并一次排空；外部会话结束提示改为中文并提示用 ＋ 重启；原 JNI 分支保留但不再使用。
3. **`TerminalRenderer.java`**：行高固定为 `round(字号像素 × 1.35)`；首行从内容区顶部起排，
   使 `rows = floor(有效高 / 行高)` 与实际绘制严格一致。
4. **`TerminalView.java`**：行列计算改为 `floor(有效宽 / 单字符宽)`、`floor(有效高 / 单行高)`（至少 2）；
   未挂载模拟器时绘制 `#0E1014`；坐标映射适配新行高；新增鼠标左键拖选文本（不改变触控/鼠标跟踪模式的行为）。
5. **`textselection/TextSelectionCursorController.java`**：新增 `updateSelectionEnd` 供鼠标拖选更新选区终点。
6. 其余文件（`TerminalEmulator`、`TerminalBuffer`、`KeyHandler`、`WcWidth`、`TerminalViewClient` 等）原样保留。

颜色主题（背景 `#0E1014`、前景/方块光标 `#DDE3EB`）、字号（13sp，10–24sp）、530ms 光标闪烁、
10000 行 transcript 均由 DeskOne 的应用层在创建会话时传入，不改模拟器默认调色板。

完整的来源、许可证与改动说明同时记录在仓库根目录 `THIRD_PARTY_NOTICES.md`。
