package com.deskone

import android.app.Application
import android.webkit.WebView

class DeskOneApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val process = if (android.os.Build.VERSION.SDK_INT >= 28) Application.getProcessName()
            else java.io.File("/proc/self/cmdline").readText().substringBefore('\u0000')
        if (process.endsWith(":office")) {
            if (android.os.Build.VERSION.SDK_INT >= 28) WebView.setDataDirectorySuffix("office")
            return
        }
        // 唯一 System WebView 会在 Activity 附加时创建；必须在创建前开启调试。
        WebView.setWebContentsDebuggingEnabled(true)
        container = AppContainer(this)
        container.start()
    }
}