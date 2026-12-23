package com.mio.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import com.mio.MainActivity
import com.mio.R

/**
 * 后台任务与待授权的系统通知入口。
 * 只发布固定短语（见 [NotificationCopy]），不包含对话标题、正文、路径或原始错误；
 * 详情放在私有通知里并附通用公开版本，安全锁屏上不会显示具体内容。
 */
object DeskNotifications {
    /** 点击通知后 MainActivity 要打开并选中的线程。 */
    const val EXTRA_THREAD_ID = "com.mio.notification.THREAD_ID"
    // 只接受本进程签发且未消费的重试操作。进程重启后旧通知仅打开对应会话。
    private val retries = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    internal fun takeRetry(thread: String, ticket: String?): String? {
        val issued = retries[thread] ?: return null
        return if (ticket == issued.first && retries.remove(thread, issued)) issued.second else null
    }

    const val EXTRA_QUICK_RETRY = "com.mio.notification.QUICK_RETRY"

    private const val ACTION_OPEN_THREAD = "com.mio.notification.OPEN_THREAD"
    private const val CHANNEL_TASKS = "deskone-background-tasks"
    private const val CHANNEL_AUTH = "deskone-pending-auth"
    private const val NOTIFICATION_ID = 3210
    internal const val TAG_PREFIX = "deskone-bg-"
    private const val REQUEST_CODE_BASE = 4200

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return manager.areNotificationsEnabled()
    }

    fun post(context: Context, signal: BackgroundTaskSignal): Boolean {
        if (com.mio.state.exit.ExitMarker.exited || !canPost(context)) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        ensureChannels(manager)
        val copy = NotificationCopy.of(signal)
        val auth = signal.kind == BackgroundSignalKind.APPROVAL || signal.kind == BackgroundSignalKind.QUESTION
        val option = if (auth) com.mio.state.Preference.ApprovalAlerts else com.mio.state.Preference.TaskAlerts
        if (!option.enabled) return false
        val channelId = if (auth) CHANNEL_AUTH else CHANNEL_TASKS
        val open = pendingIntent(context, signal, quickRetry = false)
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_deskone)
            .setContentTitle(copy.title)
            .setContentText(copy.text)
            .setStyle(Notification.BigTextStyle().bigText(copy.text))
            .setAutoCancel(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
            .setPublicVersion(publicVersion(context, channelId, open))
        if (copy.retryAction) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_deskone),
                    "快速重试",
                    pendingIntent(context, signal, quickRetry = true),
                ).build(),
            )
        }
        if (copy.replyAction) builder.addAction(NotificationReply.action(context, signal.threadId))
        val tag = tagFor(signal)
        return runCatching { manager.notify(tag, NOTIFICATION_ID, builder.build()) }.isSuccess
    }

    /** 替换原通知以结束系统的“发送中”状态；直接撤下在新版 Android 上可能残留。 */
    internal fun postReplyResult(context: Context, threadId: String, state: com.mio.state.Delivery?) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val signal = BackgroundTaskSignal(threadId, BackgroundSignalKind.COMPLETED)
        val open = pendingIntent(context, signal, quickRetry = false)
        val copy = NotificationCopy.reply(state)
        val notification = Notification.Builder(context, CHANNEL_TASKS)
            .setSmallIcon(R.drawable.ic_deskone)
            .setContentTitle(copy.title)
            .setContentText(copy.text)
            .setOnlyAlertOnce(true)
            .apply { if (state == com.mio.state.Delivery.SENT) setTimeoutAfter(4_000L) }
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setPublicVersion(publicVersion(context, CHANNEL_TASKS, open))
            .build()
        runCatching { manager.notify(tagFor(signal), NOTIFICATION_ID, notification) }
    }

    /** 回到前台后清掉本模块发过的通知；按 tag 前缀过滤，不碰 AgentHostService 的常驻通知。 */
    fun cancelAll(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val active = runCatching { manager.activeNotifications }.getOrNull() ?: return
        for (item in active) {
            val tag = item.tag ?: continue
            if (tag.startsWith(TAG_PREFIX)) manager.cancel(tag, item.id)
        }
    }

    /** 任务通知复用现有两个渠道。 */
    internal fun channel(context: Context, attention: Boolean): String {
        context.getSystemService(NotificationManager::class.java)?.let(::ensureChannels)
        return if (attention) CHANNEL_AUTH else CHANNEL_TASKS
    }

    private fun ensureChannels(manager: NotificationManager) {
        val tasks = NotificationChannel(CHANNEL_TASKS, "后台任务", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "后台对话完成或异常时提醒"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
        }
        val auth = NotificationChannel(CHANNEL_AUTH, "待授权", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "有操作或问题等待确认时提醒"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
        }
        manager.createNotificationChannels(listOf(tasks, auth))
    }

    private fun publicVersion(context: Context, channelId: String, open: PendingIntent): Notification =
        Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_deskone)
            .setContentTitle("Mio")
            .setContentText("后台任务有更新，解锁查看")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .build()

    private fun pendingIntent(context: Context, signal: BackgroundTaskSignal, quickRetry: Boolean): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_THREAD
            putExtra(EXTRA_THREAD_ID, signal.threadId)
            if (quickRetry && signal.retryMessageId != null) {
                val ticket = java.util.UUID.randomUUID().toString()
                retries[signal.threadId] = ticket to signal.retryMessageId
                putExtra(EXTRA_QUICK_RETRY, ticket)
            }
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        intent.data = android.net.Uri.Builder().scheme("deskone").authority("task").appendPath(tagFor(signal)).appendPath(if (quickRetry) "retry" else "open").build()
        val requestCode = REQUEST_CODE_BASE + (tagFor(signal) + if (quickRetry) "#retry" else "").hashCode()
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun tagFor(signal: BackgroundTaskSignal): String =
        TAG_PREFIX + signal.kind.name.lowercase() + "-" + signal.threadId
}