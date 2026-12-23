// Modified for DeskOne: 替换 dsh-go 的 DshService，只保持 agent-host 进程与通知。
package com.mio.engine.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.mio.MainActivity
import com.mio.R

/** 前台保活服务。运行时本身由 RuntimeController 拥有，服务只负责系统生命周期通知。 */
class AgentHostService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            stopSelfSafely()
            return START_NOT_STICKY
        }
        ensureChannel(this)
        val notification = buildNotification(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        running = true
        // 系统回收后重建服务时，一并恢复 Agent 主机。
        (application as? com.mio.DeskOneApplication)?.container?.wakeHost()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    /** 兼容旧后台保护调用；Agent 主机的保活由前台服务自身承担。 */
    internal fun syncWakeLock() = Unit
    internal fun setLocationForeground(enabled: Boolean): Boolean = false

    private fun stopSelfSafely() {
        running = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    companion object {
        const val ACTION_END = "com.mio.engine.AGENT_HOST_END"
        private const val CHANNEL_ID = "deskone-agent-host"
        private const val NOTIFICATION_ID = 3090
        @Volatile private var running = false

        val active: Boolean get() = running

        /** 返回系统是否允许启动；后台启动可能被拒绝。 */
        fun begin(context: Context): Boolean = running || runCatching {
            ContextCompat.startForegroundService(context, Intent(context, AgentHostService::class.java).setAction(ACTION_END + ".START"))
        }.isSuccess

        fun end(context: Context) {
            runCatching { context.startService(Intent(context, AgentHostService::class.java).setAction(ACTION_END)) }
            running = false
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Agent 主机", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            )
        }

        private fun buildNotification(context: Context): Notification {
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(context, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(context)
            return builder
                .setSmallIcon(R.drawable.ic_deskone)
                .setContentTitle("Mio")
                .setContentText("Agent 主机运行中")
                .setOngoing(true)
                .setContentIntent(open)
                .build()
        }
    }
}
