package com.deskone.data.terminal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * PTY 窗口尺寸防抖器：连续请求只保留最后一次，静默 [delayMs] 后回调一次。
 * [initial] 是 Guest 进程启动时 argv 里已带的初始尺寸，与之相同的请求不会重复通知。
 * 输入到达前可调用 [flush] 立即发送待定尺寸，保证 `stty size` 与随后输入的顺序一致。
 */
class TerminalSizeDebouncer(
    private val scope: CoroutineScope,
    private val delayMs: Long = TerminalConfig.SIZE_DEBOUNCE_MS,
    initial: Pair<Int, Int> = TerminalConfig.DEFAULT_ROWS to TerminalConfig.DEFAULT_COLS,
    private val onNotify: (rows: Int, cols: Int) -> Unit,
) {
    private var sentRows: Int = TerminalConfig.clampRows(initial.first)
    private var sentCols: Int = TerminalConfig.clampCols(initial.second)
    private var pending: Pair<Int, Int>? = null
    private var job: Job? = null

    @Synchronized
    fun request(rows: Int, cols: Int) {
        val next = TerminalConfig.clampRows(rows) to TerminalConfig.clampCols(cols)
        if (next == pending || next == (sentRows to sentCols)) {
            // 回到已发送尺寸：撤销尚未触发的中间状态。
            if (next == (sentRows to sentCols) && pending != null) {
                job?.cancel()
                job = null
                pending = null
            }
            return
        }
        pending = next
        job?.cancel()
        job = scope.launch {
            delay(delayMs)
            deliverFromTimer(next)
        }
    }

    /** 立即发送待定尺寸；没有待定变更时什么也不做。 */
    @Synchronized
    fun flush() {
        val next = pending ?: return
        job?.cancel()
        job = null
        deliver(next)
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
        job = null
        pending = null
    }

    /** 当前待发送尺寸（未触发防抖或尚未 flush 时非空）。 */
    @Synchronized
    fun pendingSize(): Pair<Int, Int>? = pending

    /** 最近一次已通知/已作为初值的尺寸。 */
    @Synchronized
    fun sentSize(): Pair<Int, Int> = sentRows to sentCols

    @Synchronized
    private fun deliverFromTimer(expected: Pair<Int, Int>) {
        job = null
        // 若期间被 cancel 或替换，不发送过期尺寸。
        if (pending != expected) return
        deliver(expected)
    }

    private fun deliver(next: Pair<Int, Int>) {
        pending = null
        if (next.first == sentRows && next.second == sentCols) return
        sentRows = next.first
        sentCols = next.second
        onNotify(next.first, next.second)
    }
}
