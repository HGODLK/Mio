# DeskOne（Android 平板工作台，实验版 v0.0.1）

DeskOne 是一个原生 Android 平板桌面工作台：Jetpack Compose 声明式 UI（仅 WebView 与终端视图通过 AndroidView 隔离接入），左侧项目/线程栏，中间对话流与双层叠片 Composer，右侧按需打开的工作台（唯一 System WebView 浏览器 / 代码 / Office 预览 / 终端）。

> 基于 [ccch1mneyyy/dsh-go](https://github.com/ccch1mneyyy/dsh-go) 二次开发，遵循 AGPL-3.0 许可。本项目未使用上游官方名称、Logo 与吉祥物美术资产。

## 构建

```powershell
.\gradlew.bat assembleDebug
```

- `namespace = com.deskone`，`applicationId = io.github.shuyunr.deskone`
- `versionCode = 1`，`versionName = 0.0.1-冰美式`
- 导出 APK 按版本命名为 `0.0.1-冰美式.apk`（由 `app/build/outputs/apk/debug/app-debug.apk` 复制得到）

## 主要结构

| 路径 | 说明 |
| --- | --- |
| `app/src/main/java/com/deskone/ui/` | Compose 界面：侧栏、对话、Composer、模型滑块、Git 变更树、代码/Office/浏览器工作台 |
| `app/src/main/java/com/deskone/state/` | 轻量 StateHolder：外壳状态、线程、设置、对话编排、工作区、Office |
| `app/src/main/java/com/deskone/data/network/` | OpenAI / Anthropic 兼容 SSE 流式客户端、DSH 桥接探测 |
| `app/src/main/java/com/deskone/cdp/` | LocalSocket 连 `webview_devtools_remote_<pid>`，回环转发 `127.0.0.1:9222` |
| `app/src/main/java/com/deskone/data/workspace/` | 真实文件工作区、JGit、行级 Diff、Markdown/CSV/XLSX/DOCX 解析 |
| `app/src/main/java/com/deskone/core/runtime/` | 参照 dsh-go 运行时约束：rootfs 归档导入与 SHA-256 记录、启动入口预留（未捆绑 rootfs） |

## 说明

- 模型渠道的 API Key 优先用 AndroidKeyStore AES-GCM 加密保存，不可用时回退到应用私有目录（设置 → 模型渠道），不写入源码与 Git。
- 右侧工作台默认关闭，由顶栏开关或"定位代码 / 查看 WebView CDP"等入口按需打开。
- 对话区左侧的悬浮半透明轮次标尺：每条刻度代表一轮对话，滚轮或拖动可上下滑动，悬停显示该轮提问/回答摘要，点击跳到该轮。

