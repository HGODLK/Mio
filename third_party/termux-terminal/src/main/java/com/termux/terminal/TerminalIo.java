package com.termux.terminal;

/**
 * DeskOne 新增：外部终端会话的字节传输后端。
 *
 * <p>Termux 原生的 {@link TerminalSession} 会在本机用 JNI 创建 PTY 子进程；DeskOne 的 shell
 * 运行在 PRoot Guest 内，由 Android 侧的 GuestPty 通过 Python 桥持有真正的 PTY，因此这里把
 * 输入、窗口尺寸与结束请求抽成最小接口，交给外部实现。输出由外部通过
 * {@link TerminalSession#appendOutput(byte[], int, int)} 送回模拟器。</p>
 */
public interface TerminalIo {

    /** 用户输入或终端查询产生的字节（UTF-8 / 控制序列），原样送到 Guest PTY。 */
    void write(byte[] data, int offset, int count);

    /** 窗口尺寸变化，外部需通过 TIOCSWINSZ/ioctl 通知真实终端进程。 */
    void resize(int columns, int rows, int cellWidthPixels, int cellHeightPixels);

    /** 显式结束会话（结束菜单/重启前调用）。 */
    void finish();
}
