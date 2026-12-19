package com.deskone.data.terminal

/** 终端模块的固定参数（与任务书视觉/行为约定一一对应，ui 与 data 层共用）。 */
object TerminalConfig {
    /** 滚动缓冲行数；同时用于 Termux 模拟器 transcript 与纯文本镜像。 */
    const val SCROLLBACK_LINES = 10_000

    /** PTY 在拿到实际布局前的合理初值（行列）。 */
    const val DEFAULT_ROWS = 24
    const val DEFAULT_COLS = 80
    const val MIN_ROWS = 2
    const val MIN_COLS = 2
    const val MAX_ROWS = 500
    const val MAX_COLS = 1000

    /** 窗口尺寸通知防抖：拖动结束静默 80ms 后才把最终行列发给真实 PTY。 */
    const val SIZE_DEBOUNCE_MS = 80L

    /** 方块光标闪烁周期。 */
    const val CURSOR_BLINK_MS = 530

    const val DEFAULT_FONT_SP = 13
    const val MIN_FONT_SP = 10
    const val MAX_FONT_SP = 24

    /** 行高 = 字号 × 1.35，与 TerminalRenderer 内的公式保持一致。 */
    const val LINE_HEIGHT_MULTIPLIER = 1.35f

    /** 终端正文内容边距。 */
    const val CONTENT_PADDING_DP = 10

    /** 标题行高度，与其他工具窗口标题行一致。 */
    const val TITLE_ROW_DP = 32

    const val TERMINAL_BACKGROUND = 0xFF0E1014.toInt()
    const val TERMINAL_FOREGROUND = 0xFFDDE3EB.toInt()
    const val TERMINAL_CURSOR = 0xFFDDE3EB.toInt()

    val DEFAULT_GUEST_PATH = "/root/workspace"

    fun clampRows(rows: Int): Int = rows.coerceIn(MIN_ROWS, MAX_ROWS)
    fun clampCols(cols: Int): Int = cols.coerceIn(MIN_COLS, MAX_COLS)
    fun clampFontSp(sp: Int): Int = sp.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
}
