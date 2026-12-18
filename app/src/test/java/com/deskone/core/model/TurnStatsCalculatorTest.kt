package com.deskone.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnStatsCalculatorTest {
    private fun user(text: String) = ChatMessage(id = "u-$text", role = MessageRole.USER, content = text)

    private fun assistant(text: String, thinkingMs: Long = 0L, tools: Int = 0) = ChatMessage(
        id = "a-$text",
        role = MessageRole.ASSISTANT,
        content = text,
        thinkingDurationMs = thinkingMs,
        toolCalls = List(tools) { i -> ToolCallState(id = "tool-$i", name = "read_file", argumentsJson = "{}") },
    )

    @Test
    fun pairsUserAndAssistantIntoOneTurn() {
        val summary = TurnStatsCalculator.summarize(listOf(user("你好"), assistant("你好！")))
        assertEquals(1, summary.turnCount)
        assertEquals(2, summary.totalMessages)
        assertEquals(2, summary.questionChars)
        assertEquals(3, summary.answerChars)
        assertEquals(0, summary.turns[0].startMessageIndex)
        assertEquals("你好", summary.turns[0].question)
        assertEquals("你好！", summary.turns[0].answer)
    }

    @Test
    fun countsMultipleTurnsAndAggregates() {
        val summary = TurnStatsCalculator.summarize(
            listOf(
                user("第一问"), assistant("第一答", thinkingMs = 900L, tools = 2),
                user("第二问很长"), assistant("第二答"),
            ),
        )
        assertEquals(2, summary.turnCount)
        assertEquals(4, summary.totalMessages)
        assertEquals(8, summary.questionChars)
        assertEquals(6, summary.answerChars)
        assertEquals(900L, summary.thinkingMs)
        assertEquals(2, summary.toolCallCount)
        assertEquals(2, summary.turns[1].startMessageIndex)
        assertEquals(3, summary.maxAnswerChars)
        assertEquals(3, summary.averageAnswerChars)
    }

    @Test
    fun orphanAssistantBecomesItsOwnTurn() {
        val summary = TurnStatsCalculator.summarize(listOf(assistant("孤立回复")))
        assertEquals(1, summary.turnCount)
        assertNull(summary.turns[0].user)
        assertEquals("孤立回复", summary.turns[0].answer)
        assertEquals(0, summary.turns[0].startMessageIndex)
    }

    @Test
    fun userWithoutAssistantStillCountsAsTurn() {
        val summary = TurnStatsCalculator.summarize(listOf(user("还没回复")))
        assertEquals(1, summary.turnCount)
        assertTrue(summary.turns[0].streaming.not())
        assertEquals(0, summary.turns[0].answerChars)
    }

    @Test
    fun emptyMessagesGiveEmptySummary() {
        val summary = TurnStatsCalculator.summarize(emptyList())
        assertEquals(0, summary.turnCount)
        assertEquals(0, summary.questionChars)
        assertEquals(0, summary.maxAnswerChars)
    }
}
