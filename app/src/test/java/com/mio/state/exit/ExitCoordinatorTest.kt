package com.mio.state.exit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitCoordinatorTest {
    private class Fake : ExitActions {
        val log = ArrayList<String>()
        var impact = ExitImpact()
        @Volatile var block: String? = null
        var unsaved = emptyList<String>()
        var stuck = emptyList<String>()
        var draftFails = false
        override fun impact() = impact
        override fun blocking() = block
        override suspend fun saveAll() = unsaved.also { log += "save" }
        override suspend fun keepDrafts() { if (draftFails) error("磁盘已满"); log += "drafts" }
        override fun close() { log += "close" }
        override fun reopen() { log += "reopen" }
        override val steps = listOf(
            ExitStep("终端") { delay(5); log += "pty"; emptyList() },
            ExitStep("主机") { log += "host"; stuck },
        )
    }

    private fun run(fake: Fake, block: suspend (ExitCoordinator) -> Unit) = runBlocking {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        withTimeout(5_000) { block(ExitCoordinator(scope, fake, 5)) }
    }

    @Test fun `无活动时直接退出且先存草稿再关入口`() {
        val fake = Fake()
        run(fake) {
            it.request(); it.request()
            it.stage.first { stage -> stage == ExitStage.Done }
        }
        assertEquals(listOf("drafts", "close", "pty", "host"), fake.log)
    }

    @Test fun `有影响时先确认并可取消`() {
        val fake = Fake().apply { impact = ExitImpact(listOf("一个终端")) }
        run(fake) {
            it.request()
            assertTrue(it.stage.value is ExitStage.Confirm)
            it.cancel()
            assertEquals(ExitStage.Idle, it.stage.value)
        }
        assertTrue(fake.log.isEmpty())
    }

    @Test fun `不可中断写入期间等待且可取消`() {
        val fake = Fake().apply { block = "正在安装运行环境" }
        run(fake) {
            it.request()
            it.stage.first { stage -> stage == ExitStage.Waiting("正在安装运行环境") }
            assertTrue(fake.log.isEmpty())
            it.cancel()
            it.request()
            fake.block = null
            it.stage.first { stage -> stage == ExitStage.Done }
        }
        assertEquals(1, fake.log.count { it == "close" })
    }

    @Test fun `保存失败回到确认页且不停止任何东西`() {
        val fake = Fake().apply { impact = ExitImpact(unsaved = listOf("a.kt")); unsaved = listOf("a.kt") }
        run(fake) {
            it.request(); it.confirm(save = true)
            assertTrue(it.stage.value is ExitStage.Confirm)
        }
        assertEquals(listOf("save"), fake.log)
    }

    @Test fun `草稿写不进去时不继续停止`() {
        val fake = Fake().apply { draftFails = true }
        run(fake) {
            it.request()
            it.stage.first { stage -> stage is ExitStage.Failed }
        }
        assertTrue(fake.log.isEmpty())
    }

    @Test fun `有残留时可重试且不重复落盘`() {
        val fake = Fake().apply { stuck = listOf("node") }
        run(fake) {
            it.request()
            assertEquals(ExitStage.Failed(listOf("node")), it.stage.first { stage -> stage is ExitStage.Failed })
            fake.stuck = emptyList()
            it.retry()
            it.stage.first { stage -> stage == ExitStage.Done }
            it.onReopened()
            assertEquals(ExitStage.Idle, it.stage.value)
        }
        assertEquals(listOf("drafts", "close", "pty", "host", "pty", "host", "reopen"), fake.log)
    }

    @Test fun `草稿编码往返并按顺序合并排队消息`() {
        val drafts = ExitDrafts(mapOf("t" to "你好\n\"引号\""), listOf(EditorDraft("p", "a/b.kt", "新", "旧", "h")))
        assertEquals(drafts, ExitDrafts.decode(drafts.encode()))
        assertEquals("草稿\n\n一\n\n二", ExitDrafts.merge("草稿", listOf("一", " ", "二")))
    }
}
