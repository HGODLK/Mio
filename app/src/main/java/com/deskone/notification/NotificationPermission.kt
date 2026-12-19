package com.deskone.notification

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.ActivityResultLauncher

/** Android 13+ 通知权限只主动请求一次；用户拒绝后不再反复弹窗，交由系统设置管理。 */
object NotificationPermission {
    private const val PREFS = "deskone_notification_state"
    private const val KEY_ASKED = "post_notifications_asked"

    fun needsRequest(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_ASKED, false)
    }

    fun requestIfNeeded(context: Context, launcher: ActivityResultLauncher<String>) {
        if (!needsRequest(context)) return
        markAsked(context)
        runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    private fun markAsked(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ASKED, true).apply()
    }
}