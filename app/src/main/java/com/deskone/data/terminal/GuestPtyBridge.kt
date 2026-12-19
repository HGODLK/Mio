package com.deskone.data.terminal

/**
 * 运行在 Guest 内（经 PRoot + `/usr/bin/python3 -I -u -c`）的 PTY 桥源码。
 *
 * 职责：
 * 1. `pty.fork()` 后由子进程 exec 真实交互式 bash（`--noprofile --norc -i`，不加 `--noediting`），
 *    环境固定 `TERM=xterm-256color`、`COLORTERM=truecolor`、`LANG=C.UTF-8`。
 * 2. 单线程事件循环：只把 PTY master 的输出字节原样写到 stdout（终端字节流不被任何控制消息污染）。
 * 3. 以非阻塞方式读取 Android 写在 stdin 的帧协议（见 [TerminalProtocol]）：输入字节写 master，
 *    resize 帧用 `fcntl.ioctl(master, termios.TIOCSWINSZ, ...)` 通知真实终端进程。
 * 4. stdin EOF（或未知帧）时关闭 master 让 shell 收到挂断；最后把子进程退出状态作为自身退出码。
 */
internal object GuestPtyBridge {
    val SCRIPT: String = """
import errno
import fcntl
import os
import pty
import select
import struct
import sys
import termios

TYPE_INPUT = 1
TYPE_RESIZE = 2
HEADER_BYTES = 5


def write_all(fd, data):
    view = memoryview(data)
    while view:
        try:
            written = os.write(fd, view)
        except InterruptedError:
            continue
        if written <= 0:
            raise OSError(errno.EPIPE, "write returned 0")
        view = view[written:]


def set_winsize(fd, rows, cols):
    rows = max(2, min(int(rows), 500))
    cols = max(2, min(int(cols), 1000))
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))


def main():
    cwd = sys.argv[1]
    rows = int(sys.argv[2])
    cols = int(sys.argv[3])
    os.chdir(cwd)

    pid, master = pty.fork()
    if pid == 0:
        # 子进程：真实交互式 bash（保留 readline 行编辑能力），环境变量与任务书一致。
        env = dict(os.environ)
        env.update({
            "HOME": "/root",
            "USER": "root",
            "LOGNAME": "root",
            "SHELL": "/bin/bash",
            "PATH": "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TERM": "xterm-256color",
            "COLORTERM": "truecolor",
            "LANG": "C.UTF-8",
            "PS1": r"\u@deskone:\w# ",
            "HISTFILE": "/root/.bash_history",
        })
        try:
            os.execvpe("/bin/bash", ["/bin/bash", "--noprofile", "--norc", "-i"], env)
        except BaseException as exc:
            try:
                os.write(2, ("bash start failed: %s\r\n" % exc).encode("utf-8", "replace"))
            finally:
                os._exit(127)

    # 父进程：先设置初始窗口尺寸；stdin 以非阻塞方式参与 select，用 pending 缓冲半截帧。
    try:
        os.set_blocking(0, False)
    except (AttributeError, OSError):
        flags = fcntl.fcntl(0, fcntl.F_GETFL)
        fcntl.fcntl(0, fcntl.F_SETFL, flags | os.O_NONBLOCK)
    set_winsize(master, rows, cols)

    pending = bytearray()
    stdin_open = True
    try:
        while True:
            watch = [master]
            if stdin_open:
                watch.append(0)
            try:
                ready, _, _ = select.select(watch, [], [], 0.5)
            except (OSError, ValueError):
                break
            if 0 in ready:
                try:
                    chunk = os.read(0, 65536)
                except BlockingIOError:
                    chunk = None
                except OSError:
                    chunk = b""
                if chunk is None:
                    pass
                elif not chunk:
                    # 控制通道 EOF：关闭 master 向 shell 发送 SIGHUP，结束事件循环。
                    stdin_open = False
                    pending.clear()
                    try:
                        os.close(master)
                    except OSError:
                        pass
                    break
                else:
                    pending.extend(chunk)
                    while pending:
                        kind = pending[0]
                        if kind == TYPE_INPUT:
                            if len(pending) < HEADER_BYTES:
                                break
                            length = struct.unpack(">I", bytes(pending[1:5]))[0]
                            if len(pending) < HEADER_BYTES + length:
                                break
                            payload = bytes(pending[HEADER_BYTES:HEADER_BYTES + length])
                            del pending[:HEADER_BYTES + length]
                            if payload:
                                write_all(master, payload)
                        elif kind == TYPE_RESIZE:
                            if len(pending) < HEADER_BYTES:
                                break
                            new_rows, new_cols = struct.unpack(">HH", bytes(pending[1:5]))
                            del pending[:HEADER_BYTES]
                            try:
                                set_winsize(master, new_rows, new_cols)
                            except OSError:
                                pass
                        else:
                            # 未知帧：丢弃控制通道，避免把非法字节写进 PTY。
                            stdin_open = False
                            pending.clear()
                            try:
                                os.close(master)
                            except OSError:
                                pass
                            break
                    if not stdin_open:
                        break
            if master in ready:
                try:
                    data = os.read(master, 65536)
                except OSError as exc:
                    if exc.errno == errno.EINTR:
                        continue
                    if exc.errno in (errno.EAGAIN, errno.EWOULDBLOCK):
                        continue
                    break
                if not data:
                    break
                try:
                    # 终端输出只由这里原样转发到 stdout，不混入任何控制消息。
                    write_all(1, data)
                except OSError:
                    break
    except OSError:
        pass

    # 回收子进程状态；输入通道关闭触发的 SIGHUP 会促使 bash 退出。
    try:
        _, status = os.waitpid(pid, 0)
    except OSError:
        status = 0
    if os.WIFEXITED(status):
        code = os.WEXITSTATUS(status)
    elif os.WIFSIGNALED(status):
        code = 128 + os.WTERMSIG(status)
    else:
        code = 1
    os._exit(code)


if __name__ == "__main__":
    main()
""".trimIndent()
}