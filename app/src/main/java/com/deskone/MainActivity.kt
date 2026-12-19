package com.deskone

import com.deskone.ui.handleShortcut
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import com.deskone.motion.DeskMotionDurationScale
import com.deskone.motion.deskFrameClock
import com.deskone.ui.DeskOneApp

class MainActivity : ComponentActivity() {
    private val container: AppContainer
        get() = (application as DeskOneApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        container.browserController.attach(this)
        val composition = window.decorView.createLifecycleAwareWindowRecomposer(DeskMotionDurationScale + deskFrameClock(), lifecycle)
        setContent(parent = composition) {
            DeskOneApp(container)
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // 复用当前页面的返回栈，根页面没有可退层级时不退出应用。
        if (event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE && event.hasNoModifiers() &&
            onBackPressedDispatcher.hasEnabledCallbacks()
        ) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                onBackPressedDispatcher.onBackPressed()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyShortcut(keyCode: Int, event: android.view.KeyEvent): Boolean =
        container.graph?.handleShortcut(event) == true || super.onKeyShortcut(keyCode, event)

    override fun onStart() {
        super.onStart()
        inForeground = true
    }

    override fun onResume() {
        super.onResume()
        // 权限可能在设置页关闭后、直接从系统页面授予或撤销：回前台统一核对，全盘挂载的变更由控制器按需重启主机应用。
        container.graph?.features?.refreshFullAccess()
    }

    override fun onStop() {
        inForeground = false
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) container.browserController.detach(destroy = true)
        super.onDestroy()
    }

    companion object {
        @Volatile
        var inForeground: Boolean = false
    }
}
