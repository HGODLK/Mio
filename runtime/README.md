# DeskOne 运行时

DeskOne 自带一套精简的 Linux 根文件系统，经 APK 内的 Termux PRoot 运行。它只包含 Ubuntu Base 24.04.5、Node.js 24.22.3、常用命令行工具和从 [dsh-go](https://github.com/ccch1mneyyy/dsh-go) 5f65097 复制的独立 `agent-host`（AGPL-3.0）。**不含** `@deepseek-ai/dsh`、旧桥插件、pnpm、`runtime/patches`、Java、Go、Rust 或 C/C++ 编译器；这些 Agent 和工具链在 App 里按需下载。

## 构建

需要 x86_64 Linux、联网，以及 `bash curl sha256sum python3 tar xz file gpgv openssl`；`gpgv` 用来验证 Ubuntu 仓库的 InRelease，未安装时用发行版包管理器装 `gpgv`。

```bash
# 在仓库根目录；只构建手机用的 arm64
bash runtime/build-runtime.sh arm64-v8a

# 也可指定 x86_64（MuMu 等模拟器验证），不传 ABI 时两者都构建
bash runtime/build-runtime.sh

# 分层产物（schema 2：base + engine），供后续升级只替换 engine
RUNTIME_LAYERS=1 bash runtime/build-runtime.sh arm64-v8a

# 可选：输出到别处 / gzip 压缩
RUNTIME_OUT=/tmp/deskone-out COMPRESS=gz bash runtime/build-runtime.sh arm64-v8a
```

脚本按文件内容哈希缓存输入到 `runtime/.cache/`，中间目录为 `runtime/.work/`。启动前会 `bash -n runtime/build-runtime.sh` 自检；装有 `shellcheck` 时可再跑 `shellcheck runtime/build-runtime.sh`。

> 本项目在 Windows x86_64 Git Bash（MSYS2）下用同一脚本实际完成了 arm64 构建；官方目标仍是 x86_64 Linux。Windows 无法直接运行 arm64 ELF，功能自测请在 Linux、MuMu 或真机上做。

## 产物

构建后位于 `runtime/out/<abi>/`，Gradle 的 `runtimeOut` 直接读取此目录并打进 APK：

| 路径 | 说明 |
| --- | --- |
| `assets/runtime/rootfs-<abi>.tar.xz` | 完整 rootfs（默认单层，schema 1） |
| `assets/runtime/base-<abi>.tar.xz` + `engine-<abi>.tar.xz` | `RUNTIME_LAYERS=1` 的两层产物 |
| `assets/runtime/manifest.json` | 版本、哈希、功能开关和启动模板 |
| `assets/runtime/licenses/` | DeskOne、agent-host、proot、talloc、shmem 的许可原文 |
| `jniLibs/<abi>/lib{proot,proot-loader,talloc,android-shmem}.so` | Termux PRoot 与依赖；SONAME 已改写为 APK 可打包的 `libtalloc.so` |
| `build-report.json` | ABI 审计、解包大小、来源体积、额外 deb 清单和警告 |
| `debug/<runtimeVersion>/opt/node/bin/node` | 置零 DWARF 前的原 Node，仅供定位问题，不打包 |

`runtime/out/`、缓存和中间目录都被 `.gitignore` 排除；`runtime/locks/ubuntu-noble-<arch>.json` 记录 main + universe 递归解析的确定包版本与 SHA-256，应提交。升级 apt 索引或改 `UBUNTU_EXTRA` 后用 `UPDATE_DEB_LOCK=1` 重新解析。

## 镜像内容与启动

- 预装（全部来自 Ubuntu 官方源，main + universe）：`git`、`python3`、`python3-pip`、`python3-venv`、`ripgrep`、`curl`、`jq`、`unzip`、`openssh-client`、`tzdata`、`ca-certificates` 及递归依赖。保留的是 Ubuntu 自带 Python，不叠加第二套 CPython。
- `manifest.json` 的 `launch.argv` 是 **guest 命令**：`/usr/local/bin/node /opt/deskone/agent-host/bin/dsh-go-agents.js serve --host 127.0.0.1 --port 0 --data /root/.deskone/agent-host`。App 的 `AgentHostLaunch` 负责加 PRoot 前缀；`launch.env` 是宿主侧 PRoot 环境变量占位符。
- 数据目录 `/root/.deskone/agent-host` 权限 `0700`，主机在其中写 `host.json`（含 url/token/pid/version，`0600`）和 `logs/agent-host.log`。App 启动前删除旧 `host.json`，就绪优先读它，读不到再解析 stdout 的 `http://127.0.0.1:<port>/?token=...`。
- App 设置 `DSH_GO_GATEWAY_HOST=127.0.0.1` 让本机服务商网关只监听回环；设置 `DSH_GO_RUNTIME_ROOT` 让主机进入手机沙箱模式（限制并发并设置 `IS_SANDBOX=1`），不设置 `DSH_GO_HOST_SUPERVISED`。
- 模型渠道、Agent 版本和下载文件都在首次启动后的用户数据目录；升级基础运行时不会重建 `/root`。

## 自测建议

```bash
bash -n runtime/build-runtime.sh
RUNTIME_LAYERS=1 bash runtime/build-runtime.sh x86_64
# 在可运行目标架构的环境（例如已 root 的 MuMu 模拟器或 arm64 Linux）里：
# chroot 解包后的 rootfs 并运行 git --version、python3 --version、python3 -m pip --version、
# python3 -m venv --help、rg --version、curl --version、jq --version、unzip -v、ssh -V、node --version、
# node /opt/deskone/agent-host/bin/dsh-go-agents.js --version。
```

子模块 `third_party/dsh-go` 不参与本目录构建，亦不被本仓库修改。