package com.deskone.state

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class ChildTarget(val thread: String, val agent: String)
internal enum class ChildDelivery(val label: String) {
    SENDING("发送中"), SUBMITTED("已提交主代理转发"), HELD("等待转发"), DELIVERED("已送达"),
    FAILED("发送失败"), UNKNOWN("未确认送达"),
}
internal data class ChildPost(
    val text: String,
    val status: ChildDelivery,
    val id: String = "local-child:" + java.util.UUID.randomUUID(),
    val createdAt: Long = System.currentTimeMillis(),
    val receipt: String? = null,
    val error: String? = null,
)
internal data class ChildMailbox(val draft: String = "", val posts: List<ChildPost> = emptyList()) {
    val busy get() = posts.lastOrNull()?.status == ChildDelivery.SENDING
}

/** 每个目标单独保存输入与回执，主会话受理不等同于子代理已收到。 */
internal class ChildMessages(
    private val scope: CoroutineScope,
    private val dispatch: suspend (String, String, String) -> String,
) {
    private val boxes = MutableStateFlow<Map<ChildTarget, ChildMailbox>>(emptyMap())
    val state = boxes.asStateFlow()

    @Synchronized fun clear(thread: String? = null) {
        boxes.value = if (thread == null) emptyMap() else boxes.value.filterKeys { it.thread != thread }
    }

    @Synchronized fun edit(target: ChildTarget, draft: String) {
        val box = boxes.value[target] ?: ChildMailbox()
        boxes.value = boxes.value + (target to box.copy(draft = draft))
    }

    @Synchronized fun send(target: ChildTarget): Boolean {
        val box = boxes.value[target] ?: return false
        if (box.busy || box.draft.isBlank()) return false
        val post = ChildPost(box.draft.trim(), ChildDelivery.SENDING)
        boxes.value = boxes.value + (target to ChildMailbox("", box.posts.takeLast(49) + post))
        scope.launch {
            val result = try {
                when (dispatch(target.thread, target.agent, post.text)) {
                    "delivered" -> post.copy(status = ChildDelivery.DELIVERED)
                    "submitted" -> post.copy(status = ChildDelivery.SUBMITTED)
                    else -> post.copy(status = ChildDelivery.UNKNOWN)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.deskone.dsh.DshRemoteException) {
                when (e.code.substringAfterLast('/')) {
                    "submission-unknown" -> post.copy(status = ChildDelivery.UNKNOWN)
                    "unsupported" -> post.copy(status = ChildDelivery.FAILED, error = "该会话不支持子代理转发")
                    "unknown-subagent" -> post.copy(status = ChildDelivery.FAILED, error = "无法确认子代理归属")
                    "bad-request" -> post.copy(status = ChildDelivery.FAILED, error = "请检查目标和消息长度")
                    else -> post.copy(status = ChildDelivery.FAILED, error = "主机未受理转发请求")
                }
            } catch (_: com.deskone.dsh.DshException) {
                post.copy(status = ChildDelivery.UNKNOWN, error = "连接中断，请先确认转发记录")
            } catch (e: Exception) {
                post.copy(status = ChildDelivery.FAILED, error = e.message?.take(140))
            }
            finish(target, post, result)
        }
        return true
    }

    @Synchronized private fun finish(target: ChildTarget, original: ChildPost, result: ChildPost) {
        val box = boxes.value[target] ?: return
        if (box.posts.lastOrNull() !== original) return
        val restore = result.status == ChildDelivery.FAILED && box.draft.isEmpty()
        boxes.value = boxes.value + (target to box.copy(
            draft = if (restore) original.text else box.draft,
            posts = box.posts.dropLast(1) + result,
        ))
    }

    @Synchronized fun observe(thread: String, events: List<JSONObject>) {
        if (boxes.value.isEmpty()) return
        for (event in events) {
            if (event.optString("type") != "agent.message") continue
            val message = event.optJSONObject("message") ?: continue
            val receipt = message.optString("messageId").takeIf { it.isNotBlank() } ?: continue
            val state = message.optString("state")
            for ((target, box) in boxes.value) {
                if (target.thread != thread) continue
                val index = box.posts.indexOfFirst { post ->
                    post.receipt == receipt || (state == "issued" && post.receipt == null &&
                        target.agent == message.optString("to") && post.text == message.optString("text") &&
                        post.status in listOf(ChildDelivery.SUBMITTED, ChildDelivery.SENDING))
                }
                if (index < 0) continue
                if (box.posts[index].status == ChildDelivery.DELIVERED) break
                val status = when (state) {
                    "issued" -> ChildDelivery.SUBMITTED
                    "delivered" -> ChildDelivery.DELIVERED
                    "held" -> ChildDelivery.HELD
                    "expired", "refused" -> ChildDelivery.FAILED
                    else -> ChildDelivery.UNKNOWN
                }
                val posts = box.posts.toMutableList()
                posts[index] = posts[index].copy(receipt = receipt, status = status)
                boxes.value = boxes.value + (target to box.copy(posts = posts))
                break
            }
        }
    }
}
