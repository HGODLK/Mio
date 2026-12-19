package com.deskone.ui.chat

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import com.deskone.core.model.QuestionGateState
import com.deskone.core.model.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * “最近回复”用量纯逻辑测试：真实模型提取、固定文案格式、null 侧按 0 展示，
 * 以及整轮运行中 / 非运行中如何挑选最近一条已完成回复。
 */
class ReplyUsageTest {

    private fun user(id: String) = ChatMessage(id = id, role = MessageRole.USER, content = "问")

    private fun assistant(
        id: String,
        text: String = "答",
        streaming: Boolean = false,
        modelId: String = "",
        inputTokens: Long? = null,
        outputTokens: Long? = null,
    ) = ChatMessage(
        id = id,
        role = MessageRole.ASSISTANT,
        content = text,
        blocks = listOf(TextBlock(id = "t:$id", text = text)),
        streaming = streaming,
        modelId = modelId,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
    )

    // ---------- 数据与格式化 ----------

    @Test fun formatsRealModelAndBothTokenCountsInOriginalFormat() {
        val usage = ReplyUsage.from(
            assistant(
                "a1",
                modelId = "[\"deskone-gateway\",\"gpt-6-luna\"]",
                inputTokens = 93391,
                outputTokens = 239,
            ),
        )!!
        // 网关组合标记里提取真实模型 ID，而不是把整串标记或网关名展示出来
        assertEquals("gpt-6-luna", usage.model)
        assertEquals(93391L, usage.inputTokens)
        assertEquals(239L, usage.outputTokens)
        assertEquals("gpt-6-luna · 输入 93391 · 输出 239 tokens", usage.text)
    }

    @Test fun missingModelOnlyShowsTokenText() {
        val usage = ReplyUsage.from(assistant("a1", modelId = "   ", inputTokens = 12, outputTokens = 34))!!
        assertEquals("", usage.model)
        assertEquals("输入 12 · 输出 34 tokens", usage.text)
        // 模型是普通真实 ID 时原样展示，不改写大小写或版本后缀
        val plain = ReplyUsage.from(assistant("a2", modelId = "gpt-6-luna", inputTokens = 1, outputTokens = 2))!!
        assertEquals("gpt-6-luna · 输入 1 · 输出 2 tokens", plain.text)
    }

    @Test fun missingTokenSideFormatsAsZeroWithoutInventingData() {
        // 仅有输入侧：输出缺失按 0 展示（保持原尾栏行为），但数据里仍保持 null，不伪造上报值
        val onlyInput = ReplyUsage.from(assistant("a1", modelId = "gpt-6-luna", inputTokens = 93391, outputTokens = null))!!
        assertEquals("gpt-6-luna · 输入 93391 · 输出 0 tokens", onlyInput.text)
        assertEquals(93391L, onlyInput.inputTokens)
        assertNull(onlyInput.outputTokens)

        // 仅有输出侧：输入缺失按 0 展示
        val onlyOutput = ReplyUsage.from(assistant("a2", modelId = "gpt-6-luna", inputTokens = null, outputTokens = 239))!!
        assertEquals("gpt-6-luna · 输入 0 · 输出 239 tokens", onlyOutput.text)
        assertNull(onlyOutput.inputTokens)
        assertEquals(239L, onlyOutput.outputTokens)

        // 无模型且仅一侧有数据：只保留 Token 文本
        val noModelOnlyInput = ReplyUsage.from(assistant("a3", inputTokens = 7))!!
        assertEquals("输入 7 · 输出 0 tokens", noModelOnlyInput.text)
    }

    @Test fun noTokenDataReturnsNullEvenWhenModelExists() {
        // 只有模型、两侧 Token 都为 null：没有用量数据，不补 0 显示假数据
        assertNull(ReplyUsage.from(assistant("a1", modelId = "gpt-6-luna")))
    }

    // ---------- 选择最近一条已完成回复 ----------

    @Test fun nonRunningPicksLatestFinishedAssistant() {
        val messages = listOf(
            user("u1"), assistant("a1", modelId = "older-model", inputTokens = 1, outputTokens = 2),
            user("u2"), assistant("a2", modelId = "gpt-6-luna", inputTokens = 93391, outputTokens = 239),
        )
        val usage = latestFinishedReplyUsage(messages, running = false)!!
        assertEquals("gpt-6-luna · 输入 93391 · 输出 239 tokens", usage.text)
        assertEquals(93391L, usage.inputTokens)
        assertEquals(239L, usage.outputTokens)
    }

    @Test fun nonRunningSkipsTrailingStreamingMessages() {
        val messages = listOf(
            user("u1"), assistant("a1", modelId = "finished", inputTokens = 7, outputTokens = 8),
            user("u2"), assistant("a2", modelId = "streaming", inputTokens = 70, outputTokens = 80, streaming = true),
        )
        val usage = latestFinishedReplyUsage(messages, running = false)!!
        assertEquals("finished · 输入 7 · 输出 8 tokens", usage.text)
    }

    @Test fun runningTurnIgnoresIntermediateAssistantMessagesAfterLastUser() {
        // 当前轮运行中：最后一条用户消息之后的助手消息即便是 streaming=false（工具间隙的中间消息），
        // 也属于当前轮，不能当成已完成回复；应回退到上一轮。
        val messages = listOf(
            user("u1"), assistant("a1", modelId = "previous", inputTokens = 100, outputTokens = 20),
            user("u2"),
            assistant("a2", modelId = "current", inputTokens = 500, outputTokens = 60, streaming = false),
            assistant("a3", modelId = "current", inputTokens = 600, outputTokens = 70, streaming = true),
        )
        val runningUsage = latestFinishedReplyUsage(messages, running = true)!!
        assertEquals("previous · 输入 100 · 输出 20 tokens", runningUsage.text)
        // 同一份消息若已不在运行中：取最后一条已完成助手消息（a3 仍在流式被跳过，取 a2）
        val idleUsage = latestFinishedReplyUsage(messages, running = false)!!
        assertEquals("current · 输入 500 · 输出 60 tokens", idleUsage.text)
    }

    @Test fun runningFallsBackToPreviousTurnWhileCurrentReplyIsStreamingOrPending() {
        val previous = assistant("a1", modelId = "gpt-6-luna", inputTokens = 93391, outputTokens = 239)
        // 当前轮已有流式助手消息（带 Token 也不能取）
        val streaming = listOf(
            user("u1"), previous,
            user("u2"), assistant("a2", modelId = "gpt-6-luna", inputTokens = 10, outputTokens = 5, streaming = true),
        )
        assertEquals("gpt-6-luna · 输入 93391 · 输出 239 tokens", latestFinishedReplyUsage(streaming, running = true)!!.text)
        // 当前轮刚提交、助手消息尚未出现：同样回退到上一轮
        val pending = listOf(user("u1"), previous, user("u2"))
        assertEquals("gpt-6-luna · 输入 93391 · 输出 239 tokens", latestFinishedReplyUsage(pending, running = true)!!.text)
    }

    @Test fun firstTurnRunningHasNoFinishedReply() {
        // 首轮运行中：最后一条用户消息之前没有已完成助手消息，返回 null（不展示上一轮数据）。
        val streaming = listOf(
            user("u1"), assistant("a1", modelId = "gpt-6-luna", inputTokens = 10, outputTokens = 5, streaming = true),
        )
        assertNull(latestFinishedReplyUsage(streaming, running = true))
        // 首轮工具间隙里的中间助手消息（streaming=false）同样不能当成完成回复
        val intermediate = listOf(
            user("u1"), assistant("a1", modelId = "gpt-6-luna", inputTokens = 10, outputTokens = 5, streaming = false),
        )
        assertNull(latestFinishedReplyUsage(intermediate, running = true))
        // 首轮刚提交、尚无任何助手消息
        assertNull(latestFinishedReplyUsage(listOf(user("u1")), running = true))
        // 没有任何用户消息的运行态同样视为没有可回退的完成回复
        assertNull(latestFinishedReplyUsage(listOf(assistant("a1", inputTokens = 10)), running = true))
        // 空列表两种状态都返回 null
        assertNull(latestFinishedReplyUsage(emptyList(), running = true))
        assertNull(latestFinishedReplyUsage(emptyList(), running = false))
    }

    @Test fun nonRunningSkipsStreamingButPicksFinishedReplyWithoutTokensAsNull() {
        // 最后一条已完成助手消息没有 Token：返回 null，不向前找更早的、带 Token 的回复来冒充“最近回复”。
        val messages = listOf(
            user("u1"), assistant("a1", modelId = "older", inputTokens = 10, outputTokens = 20),
            user("u2"), assistant("a2", modelId = "gpt-6-luna"),
        )
        assertNull(latestFinishedReplyUsage(messages, running = false))
        // 若最后一条是 stream（无 Token），跳过它后取上一条已完成回复
        val withTrailingStream = listOf(
            user("u1"), assistant("a1", modelId = "older", inputTokens = 10, outputTokens = 20),
            user("u2"), assistant("a2", modelId = "gpt-6-luna", streaming = true),
        )
        assertEquals("older · 输入 10 · 输出 20 tokens", latestFinishedReplyUsage(withTrailingStream, running = false)!!.text)
    }

    @Test fun finishedReplyWithOnlyOneTokenSideStillCountsAsUsageData() {
        val onlyInput = listOf(user("u1"), assistant("a1", modelId = "gpt-6-luna", inputTokens = 93391))
        val inputUsage = latestFinishedReplyUsage(onlyInput, running = false)!!
        assertEquals("gpt-6-luna · 输入 93391 · 输出 0 tokens", inputUsage.text)
        assertNull(inputUsage.outputTokens)

        val onlyOutput = listOf(user("u1"), assistant("a1", modelId = "gpt-6-luna", outputTokens = 239))
        val outputUsage = latestFinishedReplyUsage(onlyOutput, running = false)!!
        assertEquals("gpt-6-luna · 输入 0 · 输出 239 tokens", outputUsage.text)
        assertNull(outputUsage.inputTokens)
    }

    @Test fun extractedRealModelIsUsedInSelectedUsage() {
        val messages = listOf(
            user("u1"),
            assistant("a1", modelId = "[\"deskone-gateway\",\"gpt-6-luna\"]", inputTokens = 93391, outputTokens = 239),
        )
        val usage = latestFinishedReplyUsage(messages, running = false)!!
        assertEquals("gpt-6-luna", usage.model)
        assertEquals("gpt-6-luna · 输入 93391 · 输出 239 tokens", usage.text)
    }

    @Test fun pseudoAssistantMessagesDoNotHideRealReplyUsage() {
        val previous = assistant("a1", modelId = "gpt-6-luna", inputTokens = 93391, outputTokens = 239)
        val localError = ChatMessage(id = "agent-error-1", role = MessageRole.ASSISTANT, error = "连接失败")
        val notice = ChatMessage(id = "n9", role = MessageRole.ASSISTANT, content = "会话已结束", createdAt = 0L)
        val question = ChatMessage(
            id = "question-q1",
            role = MessageRole.ASSISTANT,
            questionGate = QuestionGateState(eventId = "q1", sessionId = "s1", question = "选哪个？"),
        )
        // 上一轮真实回复之后追加通知、错误条、提问占位（本轮失败/结束等场景）：不能把它们当“最近回复”把用量整块吞掉。
        val messages = listOf(user("u1"), previous, user("u2"), notice, localError, question)
        assertEquals(
            "gpt-6-luna · 输入 93391 · 输出 239 tokens",
            latestFinishedReplyUsage(messages, running = false)!!.text,
        )
        // 本轮运行中同样跳过这些伪消息，回退到上一轮真实回复。
        assertEquals(
            "gpt-6-luna · 输入 93391 · 输出 239 tokens",
            latestFinishedReplyUsage(messages, running = true)!!.text,
        )
        // 只有伪消息、没有真实回复：返回 null，不能把通知文本当成回复。
        assertNull(latestFinishedReplyUsage(listOf(user("u1"), notice, localError, question), running = false))
        assertNull(latestFinishedReplyUsage(listOf(user("u1"), notice, localError, question), running = true))
        // 伪消息之后的真实回复没有 Token：仍返回 null，不越过它回退到更早的真实回复。
        val realWithoutTokens = assistant("a2", modelId = "gpt-6-luna")
        assertNull(latestFinishedReplyUsage(listOf(user("u1"), previous, user("u2"), notice, realWithoutTokens), running = false))
    }
}
