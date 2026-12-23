package com.mio.usb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.mio.MainActivity
import com.mio.R
import com.mio.notification.DeskNotifications
import com.mio.state.exit.ExitMarker

/** 后台插入设备时系统授权框不能弹出，改为通知；回到前台后自动发起授权。 */
internal object UsbNotice {
    private const val CHANNEL = "mio-usb"
    private const val ID = 3320

    fun post(context: Context, names: List<String>) {
        if (ExitMarker.exited || !DeskNotifications.canPost(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "USB 设备", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, ID,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            manager.notify(ID, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_deskone)
                .setContentTitle("USB 设备已接入").setContentText(names.joinToString("、") + "，点按授权")
                .setAutoCancel(true).setContentIntent(open).build())
        }
    }

    fun clear(context: Context) { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
}
