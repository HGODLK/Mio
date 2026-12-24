package com.mio.ui.terminal

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.ClipData
import android.content.ClipboardManager
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.mio.data.terminal.GuestPty
import com.mio.data.terminal.TerminalConfig
import com.mio.data.terminal.TerminalViewBinding
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * DeskOne 的 Termux TerminalView 客户端：
 * - 硬件键盘的 Ctrl+Shift+C / Ctrl+Shift+V 由这里拦截（普通 Ctrl+C/V 等仍交给 TerminalView 原生命令映射）；
 * - 点击聚焦并唤起输入法；双指缩放按 1sp 步进调整字号（10..24sp）；
 * - 光标闪烁、屏幕刷新等回调转发给当前挂载的 TerminalView；
 * - 不接管输入内容本身，字符、方向键、Tab、Ctrl+C/D/Z/L/R 都由成熟 TerminalView 的 KeyHandler/IME 路径发送。
 */
internal class DeskTerminalViewClient(
    private val pty: GuestPty,
    private val owner: String,
    private val generation: Long,
) : TerminalViewClient, TerminalViewBinding {

    var view: TerminalView? = null

    private fun clipboard(view: TerminalView): ClipboardManager? =
        view.context.getSystemService(ClipboardManager::class.java)

    // ---- TerminalViewBinding：由 TerminalSession 的模拟器回调驱动 ----

    override fun onScreenUpdated() {
        val target = view ?: return
        val emulator = target.mEmulator
        val reading = target.topRow < 0 && emulator != null && !emulator.isAlternateBufferActive
        if (reading && emulator != null && !target.isSelectingText && !emulator.isAutoScrollDisabled) {
            target.topRow = terminalTopRow(target.topRow, emulator.scrollCounter, emulator.screen.activeTranscriptRows)
        }
        target.onScreenUpdated(reading)
    }

    override fun onCursorEnabledChanged(enabled: Boolean) {
        view?.setTerminalCursorBlinkerState(enabled, false)
    }

    // ---- 键盘、触摸与缩放 ----

    override fun onScale(scale: Float): Float {
        // 与 Termux 相同策略：累计缩放超过阈值时调整一档字号并重置累计因子。
        val delta = TerminalDimensions.fontSizeDeltaForScale(scale)
        if (delta != 0) {
            val current = pty.state.value.fontSizeSp
            pty.setFontSize(owner, current + delta)
            return 1f
        }
        return scale
    }

    override fun onSingleTapUp(e: MotionEvent) {
        val target = view ?: return
        target.requestFocus()
        target.post {
            target.context.getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(target, 0)
        }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false

    override fun shouldEnforceCharBasedInput(): Boolean = false

    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false

    override fun isTerminalViewSelected(): Boolean = view?.hasFocus() == true

    /** 正在选择文字；界面据此显示引用手柄。 */
    var selecting by androidx.compose.runtime.mutableStateOf(false)
        private set

    override fun copyModeChanged(copyMode: Boolean) { selecting = copyMode }

    /** 取出选中的输出并结束选择。 */
    fun takeSelection(): String? {
        val target = view ?: return null
        val text = target.selectedText ?: target.storedSelectedText
        target.post { target.stopTextSelectionMode() }
        return text?.takeIf { it.isNotBlank() }
    }

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean {
        // 仅 Ctrl+Shift+C/V 用于复制粘贴；Ctrl+C(0x03)、Ctrl+V(0x16) 继续交给终端。
        if (e.isCtrlPressed && e.isShiftPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_C -> {
                    copySelection()
                    return true
                }
                KeyEvent.KEYCODE_V -> {
                    pasteClipboard(session)
                    return true
                }
            }
        }
        return false
    }

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

    override fun onLongPress(event: MotionEvent): Boolean = false

    /** 辅助键的 Ctrl 对下一个按键生效。 */
    var control by androidx.compose.runtime.mutableStateOf(false)
    var focused by androidx.compose.runtime.mutableStateOf(false)

    /** 发送辅助键；方向键随终端的光标键模式编码。 */
    fun press(keyCode: Int) {
        val target = view?.takeIf { it.mTermSession != null && it.mEmulator != null } ?: return
        target.handleKeyCode(keyCode, if (control) com.termux.terminal.KeyHandler.KEYMOD_CTRL else 0)
        control = false
    }

    fun type(char: Char) {
        view?.inputCodePoint(TerminalView.KEY_EVENT_SOURCE_VIRTUAL_KEYBOARD, char.code, false, false)
    }

    override fun readControlKey(): Boolean = control

    override fun readAltKey(): Boolean = false

    override fun readShiftKey(): Boolean = false

    override fun readFnKey(): Boolean = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean {
        control = false
        return false
    }

    override fun onEmulatorSet() {
        val target = view ?: return
        target.setTerminalCursorBlinkerRate(TerminalConfig.CURSOR_BLINK_MS)
        target.setTerminalCursorBlinkerState(true, true)
    }

    // ---- 复制 / 粘贴（Termux TerminalView 自带选择与 ActionMode 复制粘贴，这里补快捷键） ----

    private fun copySelection() {
        val target = view ?: return
        val selected = target.selectedText ?: target.storedSelectedText
        if (selected.isNullOrEmpty()) return
        runCatching {
            clipboard(target)?.setPrimaryClip(ClipData.newPlainText("Mio 终端", selected))
        }
        target.stopTextSelectionMode()
    }

    private fun pasteClipboard(session: TerminalSession) {
        val target = view ?: return
        val text = runCatching {
            val clip = clipboard(target)?.primaryClip ?: return@runCatching null
            if (clip.itemCount <= 0) return@runCatching null
            clip.getItemAt(0).coerceToText(target.context)?.toString()
        }.getOrNull()
        if (text.isNullOrEmpty()) return
        if (target.isSelectingText) target.stopTextSelectionMode()
        // 走 TerminalEmulator.paste：过滤 ESC/C1、统一换行并自动适配 bracketed paste。
        val emulator = session.emulator
        if (emulator != null) emulator.paste(text) else session.write(text)
    }

    // ---- 日志（不记录输入内容） ----

    override fun logError(tag: String, message: String) {
        Log.w(TAG, "$tag: $message")
    }

    override fun logWarn(tag: String, message: String) {
        Log.w(TAG, "$tag: $message")
    }

    override fun logInfo(tag: String, message: String) = Unit
    override fun logDebug(tag: String, message: String) = Unit
    override fun logVerbose(tag: String, message: String) = Unit

    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
        Log.w(TAG, "$tag: $message", e)
    }

    override fun logStackTrace(tag: String, e: Exception) {
        Log.w(TAG, tag, e)
    }

    private companion object {
        const val TAG = "DeskTerminalView"
    }
}
