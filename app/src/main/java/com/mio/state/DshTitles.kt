package com.mio.state

import com.mio.core.model.AgentBackend
import com.mio.dsh.AgentChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun nativeTitle(raw: String?): String? = raw?.trim()?.takeUnless {
    it.isBlank() || it == "新对话" || it.equals("new chat", true) || it.equals("new session", true)
}

/** DSH 异步整理标题时可能只更新原生目录，不发送 session.title。按远端 ID 合并，不覆盖手动名称。 */
internal class DshTitles(private val scope: CoroutineScope, private val threads: ThreadRepository) {
    private var job: Job? = null
    private var requested = false

    fun refresh(channel: AgentChannel) {
        if (job?.isActive == true) {
            requested = true
            return
        }
        job = scope.launch {
            do {
                requested = false
                for (pause in listOf(500L, 2500L, 8000L)) {
                    delay(pause)
                    if (channel.isClosed()) return@launch
                    val missing = threads.threads.value.filter {
                        it.backend in setOf(AgentBackend.DSH, AgentBackend.CODEX) && !it.isDraft && !it.archived &&
                            it.remoteSessionId != null && nativeTitle(it.title) == null
                    }
                    if (missing.isEmpty()) break
                    for ((backend, targets) in missing.groupBy { it.backend }) {
                        val entries = try {
                            channel.sessions(backend.wire).associateBy { it.id }
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            continue
                        }
                        for (thread in targets) {
                            val key = thread.remoteSessionId ?: continue
                            val row = entries[key.substringAfter('/')] ?: entries[key]
                            val title = nativeTitle(stripPerTurnInjection(row?.title.orEmpty()))?.takeUnless {
                                it.startsWith("<!-- deskone:") || it.startsWith("参考上下文（字符数）") || it.startsWith("Model metadata for ")
                            } ?: if (backend == AgentBackend.CODEX && pause == 8000L) {
                                thread.messages.firstOrNull { it.role == com.mio.core.model.MessageRole.USER }
                                    ?.content?.let(::stripPerTurnInjection)?.trim()?.lineSequence()?.firstOrNull()
                                    ?.take(48)?.takeIf { it.isNotBlank() }
                            } else null
                            if (title == null) continue
                            threads.updateThread(thread.id, persistNow = true) {
                                if (it.remoteSessionId == key && nativeTitle(it.title) == null) it.copy(title = title) else it
                            }
                        }
                    }
                }
            } while (requested)
        }
    }
}
