package com.mio.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import com.mio.DeskOneApplication
import com.mio.R
import com.mio.state.Delivery
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** 通知里的“回复”动作：把输入直接发到对应会话，不打开界面。 */
internal object NotificationReply {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private const val KEY_TEXT = "reply"
    private const val EXTRA_TICKET = "com.mio.notification.REPLY_TICKET"

    // 与快速重试一致：只接受本进程签发、尚未使用的凭据，旧通知不能重复发送。
    private val tickets = ConcurrentHashMap<String, String>()

    fun action(context: Context, threadId: String): Notification.Action {
        val ticket = UUID.randomUUID().toString()
        tickets[threadId] = ticket
        val intent = Intent(context, NotificationReplyReceiver::class.java)
            .setData(android.net.Uri.Builder().scheme("deskone").authority("reply").appendPath(threadId).build())
            .putExtra(DeskNotifications.EXTRA_THREAD_ID, threadId)
            .putExtra(EXTRA_TICKET, ticket)
        // RemoteInput 需要可变 PendingIntent；目标是未导出的显式组件。
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
        return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_deskone), "回复", pending)
            .addRemoteInput(RemoteInput.Builder(KEY_TEXT).setLabel("继续对话").build())
            // 回复会让 Agent 执行操作，锁屏上需先解锁。
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAuthenticationRequired(true) }
            .build()
    }

    fun receive(context: Context, intent: Intent) {
        val threadId = intent.getStringExtra(DeskNotifications.EXTRA_THREAD_ID) ?: return
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()
        val ticket = intent.getStringExtra(EXTRA_TICKET)
        val valid = !com.mio.state.exit.ExitMarker.exited && ticket != null && tickets.remove(threadId, ticket)
        val graph = (context.applicationContext as? DeskOneApplication)?.container?.graph
        val thread = graph?.threads?.thread(threadId)
        if (text.isEmpty()) return DeskNotifications.postReplyResult(context, threadId, null)
        // 先留底再发送：发送失败或进程被回收都能在会话里找回。
        val drafts = ReplyDrafts.of(context)
        val draft = ReplyDraft(UUID.randomUUID().toString(), threadId, text)
        drafts.track(draft)
        val delivery = if (valid && thread != null && !thread.archived) graph.agent.submit(threadId, text, emptyList()) else null
        if (graph == null || delivery == null) {
            drafts.release(draft.id)
            return DeskNotifications.postReplyResult(context, threadId, null)
        }
        drafts.track(draft.copy(delivery = delivery))
        watch(context.applicationContext, graph, drafts, draft.id, threadId, delivery)
    }

    private fun watch(context: Context, graph: com.mio.AppGraph, drafts: ReplyDrafts, id: String, threadId: String, delivery: String) {
        scope.launch {
            var last: Delivery? = null
            graph.agent.delivery(threadId, delivery).takeWhile { state ->
                last = state
                if (state == Delivery.QUEUED || state == Delivery.SENDING) DeskNotifications.postReplyResult(context, threadId, state)
                state == Delivery.QUEUED || state == Delivery.SENDING
            }.collect {}
            // 失败的消息已留在会话里，可直接编辑重发，不必再留一份草稿；排队条目被用户处理后同样清掉。
            drafts.remove(id)
            if (last != null) DeskNotifications.postReplyResult(context, threadId, last)
        }
    }
}

class NotificationReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = NotificationReply.receive(context, intent)
}
