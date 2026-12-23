package com.mio.notification

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.mio.MainActivity
import com.mio.R
import com.mio.task.RunState
import com.mio.task.TaskRun

/** 任务结果通知：每次运行一条，点按直达对应记录；锁屏和文案都不含任务正文。 */
internal object TaskNotifications {
    const val EXTRA_RUN = "com.mio.notification.TASK_RUN"
    // 与其他后台提醒同一前缀，回到前台时一起清除。
    private const val TAG = DeskNotifications.TAG_PREFIX + "task-"
    private const val ID = 3211

    fun copy(run: TaskRun): NotificationCopy? = when (run.state) {
        RunState.PASSED -> NotificationCopy("任务已达标", "完成条件全部满足，点击查看结果")
        RunState.FINISHED -> NotificationCopy("计划任务已结束", "Agent 本轮已结束，点击查看")
        RunState.FAILED -> NotificationCopy("任务未达标", "有完成条件没有通过，点击处理")
        RunState.TIMEOUT -> NotificationCopy("任务已超时", "已达到总时限并停止，点击查看")
        RunState.CONFIRM -> NotificationCopy("等待你确认", "其他条件已检查，点击确认结果")
        RunState.BLOCKED -> NotificationCopy("任务需要处理", if (run.delivery == null) "尚未开始，点击查看原因并继续" else "已暂停，点击查看原因")
        RunState.UNKNOWN -> NotificationCopy("任务状态待确认", "点击核对，不会自动重复执行")
        RunState.SKIPPED -> NotificationCopy("计划任务未执行", "点击查看原因，可手动补跑")
        else -> null
    }

    fun post(context: Context, run: TaskRun) {
        val copy = copy(run) ?: return
        if (MainActivity.inForeground || com.mio.state.exit.ExitMarker.exited || !DeskNotifications.canPost(context)) return
        val attention = run.state.attention
        if (!(if (attention) com.mio.state.Preference.ApprovalAlerts else com.mio.state.Preference.TaskAlerts).enabled) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = DeskNotifications.channel(context, attention)
        val open = PendingIntent.getActivity(context, run.id.hashCode(), Intent(context, MainActivity::class.java)
            // 每次运行使用独立地址，旧通知不会被新任务的内容替换。
            .setData(android.net.Uri.Builder().scheme("deskone").authority("task").appendPath(run.id).build())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_RUN, run.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_deskone)
            .setContentTitle(copy.title).setContentText(copy.text).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).build()
        runCatching { manager.notify(TAG + run.id, ID, notification) }
    }
}
