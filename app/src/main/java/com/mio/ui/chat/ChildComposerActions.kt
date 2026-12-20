package com.mio.ui.chat

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.core.model.ChatMessage
import com.mio.core.model.MessageRole
import com.mio.state.ChildPost
import com.mio.state.SubagentItem
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette

@Composable
internal fun RowScope.ChildComposerActions(
    graph: AppGraph, threadId: String, child: SubagentItem, sending: Boolean,
    canSend: Boolean, submit: () -> Unit,
) {
    val capabilities by graph.agent.threadCapabilities.collectAsState()
    val states by graph.agent.subagents.states.collectAsState()
    val stopping = child.agentId in states[threadId]?.stopping.orEmpty()
    Text(
        if (sending) "发送中…" else "经主代理转发给 ${child.displayName}",
        color = LocalDeskPalette.current.textSecondary, fontSize = DeskType.detail,
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
    )
    if (child.running && capabilities[threadId]?.subagents == true) {
        SendActionButton(true, !stopping, { graph.agent.stopSubagent(threadId, child.agentId) }, {})
        Spacer(Modifier.width(8.dp))
    }
    SendActionButton(false, canSend, {}, submit)
}

/** 本地提交只在当前子对话展示，保持已有历史顺序，不把回执文字写入模型上下文。 */
internal fun withChildPosts(messages: List<ChatMessage>, posts: List<ChildPost>): List<ChatMessage> {
    if (posts.isEmpty()) return messages
    val result = messages.toMutableList()
    for (post in posts) {
        val index = result.indexOfLast { it.createdAt <= post.createdAt } + 1
        val label = listOfNotNull(post.status.label, post.error).joinToString(" · ")
        result.add(index, ChatMessage(post.id, MessageRole.USER, post.text + "\n" + label, createdAt = post.createdAt))
    }
    return result
}
