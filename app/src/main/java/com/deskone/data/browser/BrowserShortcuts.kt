package com.deskone.data.browser

/** 浏览器内处理的键盘快捷键；复制、粘贴、全选、撤销等仍交给 WebView/输入框原生处理。 */
enum class BrowserShortcut {
    ZOOM_IN,
    ZOOM_OUT,
    RESET_ZOOM,
    RELOAD,
    FOCUS_ADDRESS,
}

/** 纯逻辑快捷键解析，键码与 Android KeyEvent 常量一致，便于 JVM 单测。 */
object BrowserShortcuts {
    const val KEY_0 = 7
    const val KEY_L = 40
    const val KEY_R = 46
    const val KEY_EQUALS = 66
    const val KEY_MINUS = 69
    const val KEY_PLUS = 81
    const val KEY_NUMPAD_0 = 144
    const val KEY_NUMPAD_SUBTRACT = 160
    const val KEY_NUMPAD_ADD = 161

    /** 只识别 Ctrl（不按 Alt）组合；Ctrl+Shift+= 产生的 PLUS/EQUALS 同样视为放大。 */
    fun resolve(keyCode: Int, ctrl: Boolean, alt: Boolean = false, shift: Boolean = false): BrowserShortcut? {
        if (!ctrl || alt) return null
        return when (keyCode) {
            KEY_EQUALS, KEY_PLUS, KEY_NUMPAD_ADD -> BrowserShortcut.ZOOM_IN
            KEY_MINUS, KEY_NUMPAD_SUBTRACT -> BrowserShortcut.ZOOM_OUT
            KEY_0, KEY_NUMPAD_0 -> BrowserShortcut.RESET_ZOOM
            KEY_R -> BrowserShortcut.RELOAD
            KEY_L -> BrowserShortcut.FOCUS_ADDRESS
            else -> null
        }
    }
}