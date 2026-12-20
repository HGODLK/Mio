package com.deskone

import android.app.Application
import android.webkit.WebView

class DeskOneApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // 工作台 WebView 会在 Activity 附加时创建；必须在创建前开启调试。
        WebView.setWebContentsDebuggingEnabled(true)
        com.deskone.state.WorkbenchPreferences.init(this)
        container = AppContainer(this)
        container.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized && level >= TRIM_MEMORY_RUNNING_LOW && com.deskone.state.WorkbenchPreferences.autoClean) {
            container.graph?.let { com.deskone.ui.chat.trimConversationCaches(it) }
        }
    }
}