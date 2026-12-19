package com.deskone.state

import com.deskone.core.model.ChatHistoryMerge
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 历史分页场景的线程消息合并：更早页前置、不重复、普通追加与旧合并规则保持一致。 */
class HistoryPagingMergeTest {
    private fun user(id: String, text: String, state: SendState = SendState.SENT, clientId: String? = null, images: List<String> = emptyList()) =
        ChatMessage(id, MessageRole.USER, text, sendState = state, clientMessageId = clientId, imageIds = images)

    private fun assistant(id: String, content: String, createdAt: Long = 1L, anchor: String? = null) =
        ChatMessage(id, MessageRole.ASSISTANT, content, createdAt = createdAt, nativeAnchor = anchor)

    private fun pair(n: Int) = listOf(user("u:c-$n", "问$n"), assistant("turn-$n", "答$n"))

    @Test fun 更早一页的主机消息排到已有消息前面且不重复() {
        // 本地已有：最新一页（第 20、21 轮）＋一条等待确认的乐观用户消息。
        val existing = pair(20) + pair(21) + user("u:local-1", "还在等确认", SendState.ACCEPTED, "local-1")
        // 主机返回：翻到更早一页后的完整已加载窗口（第 18–21 轮），其中第 21 轮回复是更新后的最终稿。
        val incoming = pair(18) + pair(19) + pair(20) + listOf(user("u:c-21", "问21"), assistant("turn-21", "答21最终稿"))
        val merged = mergeWindowedHistory(existing, incoming)
        assertEquals(
            listOf("u:c-18", "turn-18", "u:c-19", "turn-19", "u:c-20", "turn-20", "u:c-21", "turn-21", "u:local-1"),
            merged.map { it.id },
        )
        assertEquals(merged.size, merged.map { it.id }.toSet().size)
        assertEquals("答18", merged[1].content)
        assertEquals("答21最终稿", merged[7].content)
        assertEquals(SendState.ACCEPTED, merged.last().sendState)
    }

    @Test fun 主机只回放最新一页时本地更早历史保留在前且最新一页原地更新() {
        val existing = pair(1) + pair(2) + pair(3)
        val incoming = listOf(user("u:c-2", "问2"), assistant("turn-2", "答2定稿")) + listOf(user("u:c-3", "问3"), assistant("turn-3", "答3定稿"))
        val merged = mergeWindowedHistory(existing, incoming)
        assertEquals(listOf("u:c-1", "turn-1", "u:c-2", "turn-2", "u:c-3", "turn-3"), merged.map { it.id })
        assertEquals("答1", merged[1].content)
        assertEquals("答2定稿", merged[3].content)
        assertEquals("答3定稿", merged[5].content)
    }

    @Test fun 普通追加场景与ChatHistoryMerge结果一致() {
        val optimistic = user("u:client1", "问题", SendState.ACCEPTED, "client1")
        val scenarios = listOf(
            listOf(user("u:1", "问"), assistant("turn-1", "答")) to
                listOf(user("u:1", "问"), assistant("turn-1", "答新"), user("u:2", "问2"), assistant("turn-2", "答2")),
            (listOf(user("u:old", "旧"), assistant("turn-1", "旧答"), optimistic)) to
                listOf(user("u:old", "旧"), assistant("turn-1", "旧答新"), user("u:client1", "问题"), assistant("turn-1", "新回复", createdAt = 9L)),
            (listOf(assistant("turn-1", "本地旧答"))) to
                listOf(user("u:new", "全新问题"), assistant("turn-1", "主机新答", createdAt = 5L)),
        )
        for ((existing, incoming) in scenarios) {
            assertEquals(ChatHistoryMerge.merge(existing, incoming), mergeWindowedHistory(existing, incoming))
        }
    }

    @Test fun 同名回合撞车时旧回复保留且新回放使用稳定后缀ID() {
        // 与 ChatHistoryMergeTest.replayedOldTurnDoesNotOverwriteNewTurnWithSameOrdinal 同一场景。
        val existing = listOf(
            user("u:old", "旧问题"), assistant("turn-1:100", "旧回复"),
            user("u:new", "新问题"), assistant("turn-1", "新回复", createdAt = 200L),
        )
        val incoming = listOf(user("u:old", "旧问题"), assistant("turn-1", "旧回复最终稿", createdAt = 100L))
        val merged = mergeWindowedHistory(existing, incoming)
        assertEquals(ChatHistoryMerge.merge(existing, incoming), merged)
        assertEquals(listOf("u:old", "turn-1:100", "u:new", "turn-1"), merged.map { it.id })
        assertEquals("旧回复最终稿", merged[1].content)
        assertEquals("新回复", merged[3].content)
    }

    @Test fun 乐观用户消息被主机回显就地确认并保留本地图片与主机锚点() {
        val existing = listOf(user("u:client1", "问题", SendState.ACCEPTED, "client1", listOf("img-local")))
        val incoming = listOf(ChatMessage("u:client1", MessageRole.USER, "问题", clientMessageId = "client1", nativeAnchor = "native-u"))
        val merged = mergeWindowedHistory(existing, incoming).single()
        assertEquals(SendState.SENT, merged.sendState)
        assertEquals(listOf("img-local"), merged.imageIds)
        assertEquals("native-u", merged.nativeAnchor)

        // 主机的回显 id 与本地乐观 id 不同、但 clientMessageId 相同时也要就地合并，不新增重复气泡。
        val viaClientId = mergeWindowedHistory(
            listOf(user("local-u", "问题", SendState.SENDING, "client-9", listOf("img-9"))),
            listOf(ChatMessage("u:client-9", MessageRole.USER, "问题", clientMessageId = "client-9")),
        )
        assertEquals(1, viaClientId.size)
        assertEquals(SendState.SENT, viaClientId.single().sendState)
        assertEquals(listOf("img-9"), viaClientId.single().imageIds)
    }

    @Test fun 主机回放不带锚点时保留本地已持久化锚点且不覆盖更完整的已中断旧回复() {
        val existing = listOf(assistant("turn-1", "本地最终稿", anchor = "native-1"))
        val replayed = mergeWindowedHistory(existing, listOf(assistant("turn-1", "较旧回放", anchor = null))).single()
        assertEquals("native-1", replayed.nativeAnchor)
        assertEquals("较旧回放", replayed.content)

        val interrupted = ChatMessage(
            id = "turn-2", role = MessageRole.ASSISTANT, content = "中断前的长回复", interrupted = true,
            toolCalls = listOf(ToolCallState("c1", "bash", "{}"), ToolCallState("c2", "read", "{}")),
            blocks = listOf(TextBlock("t:a:1", "甲"), TextBlock("t:a:2", "乙"), TextBlock("t:a:3", "丙")),
        )
        val shorter = assistant("turn-2", "短回放").copy(blocks = listOf(TextBlock("t:a:1", "甲")))
        val kept = mergeWindowedHistory(listOf(interrupted), listOf(shorter)).single()
        assertSame(interrupted, kept)
    }

    @Test fun 本地独有消息跟随原相邻消息且空输入安全() {
        val localOnly = user("u:local-tail", "本地未发送", SendState.FAILED, null)
        val existing = pair(1) + listOf(localOnly) + pair(2)
        // 主机窗口只有第 1、2 轮：夹在中间的本地独有消息仍在第 1 轮之后、第 2 轮之前。
        val merged = mergeWindowedHistory(existing, pair(1) + pair(2))
        assertEquals(listOf("u:c-1", "turn-1", "u:local-tail", "u:c-2", "turn-2"), merged.map { it.id })
        assertEquals(
            existing,
            mergeWindowedHistory(existing, emptyList()),
        )
        assertEquals(pair(1), mergeWindowedHistory(emptyList(), pair(1)))
        assertTrue(mergeWindowedHistory(emptyList(), emptyList()).isEmpty())
    }
}
