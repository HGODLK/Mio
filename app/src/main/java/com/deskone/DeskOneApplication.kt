package com.deskone

import android.app.Application
import android.webkit.WebView

class DeskOneApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // 唯一 System WebView 会在 Activity 附加时创建；必须在创建前开启调试。
        WebView.setWebContentsDebuggingEnabled(true)
        container = AppContainer(this)
        container.start()
    }
}