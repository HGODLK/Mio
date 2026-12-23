package com.mio

import android.app.Application
import android.webkit.WebView

class DeskOneApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // 工作台 WebView 会在 Activity 附加时创建；必须在创建前开启调试。
        WebView.setWebContentsDebuggingEnabled(true)
        com.mio.state.WorkbenchPreferences.init(this)
        com.mio.state.exit.ExitMarker.init(this)
        container = AppContainer(this)
        // 主动退出后，被广播等后台事件拉起的进程不启动容器，等用户打开界面。
        if (!com.mio.state.exit.ExitMarker.exited) container.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized && level >= TRIM_MEMORY_RUNNING_LOW && com.mio.state.WorkbenchPreferences.autoClean) {
            container.graph?.let { com.mio.ui.chat.trimConversationCaches(it) }
        }
    }
}