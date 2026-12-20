package com.mio.state

import com.mio.dsh.AgentInputImage
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class WaitingInput(
    val text: String,
    val images: List<AgentInputImage>,
    val id: String = UUID.randomUUID().toString(),
)

// 只保存尚未交给后端的输入。受理后立即移交给正常消息生命周期，重连不自动重发。
internal class TurnQueue {
    private val entries = MutableStateFlow<Map<String, List<WaitingInput>>>(emptyMap())
    val state = entries.asStateFlow()
    val paused = mutableSetOf<String>()
    val editing = mutableSetOf<String>()
    val guiding = mutableSetOf<String>()
    fun items(thread: String) = entries.value[thread].orEmpty()
    fun add(thread: String, item: WaitingInput) {
        entries.update { it + (thread to (it[thread].orEmpty() + item)) }
    }
    fun edit(thread: String, id: String, text: String) {
        entries.update { all ->
            val items = all[thread] ?: return@update all
            all + (thread to items.map {
                if (it.id == id && (text.isNotBlank() || it.images.isNotEmpty())) it.copy(text = text.trim()) else it
            })
        }
    }
    fun remove(thread: String, id: String) {
        entries.update { all ->
            val rest = all[thread].orEmpty().filterNot { it.id == id }
            if (rest.isEmpty()) all - thread else all + (thread to rest)
        }
    }
    fun clear(thread: String) {
        entries.update { it - thread }
        paused.remove(thread)
        guiding.remove(thread)
        editing.remove(thread)
    }
}
