package com.deskone.core.storage

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatMessage
import com.deskone.core.model.ChatThread
import com.deskone.core.model.MessageRole
import com.deskone.core.model.ModelSource
import com.deskone.core.model.ReasoningBlock
import com.deskone.core.model.SendState
import com.deskone.core.model.TextBlock
import com.deskone.core.model.ToolCallBlock
import com.deskone.core.model.ToolCallState
import com.deskone.core.model.ToolCallStatus
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun store(dir: File = File(temp.root, "state")) = ConversationStore(dir)

    private fun user(id: String, text: String) = ChatMessage(
        id = "u:$id", role = MessageRole.USER, content = text, clientMessageId = id,
        nativeAnchor = "anchor-$id", createdAt = 10L, sendState = SendState.SENT,
    )

    private fun assistant(id: String, text: String) = ChatMessage(
        id = id, role = MessageRole.ASSISTANT, content = text, thinking = "想一想", thinkingDurationMs = 300L,
        toolCalls = listOf(ToolCallState("c1", "bash", "{\"command\":\"ls\"}", ToolCallStatus.SUCCESS, result = "ok")),
        blocks = listOf(
            ReasoningBlock("r:a1:1", "想一想", durationMs = 300L),
            ToolCallBlock("tool:c1", ToolCallState("c1", "bash", "{\"command\":\"ls\"}", ToolCallStatus.SUCCESS, result = "ok")),
            TextBlock("t:a2:1", text),
        ),
        modelId = "model-x", createdAt = 20L, durationMs = 900L, inputTokens = 12L, outputTokens = 34L,
        nativeAnchor = "assistant-$id",
    )

    private fun thread(id: String, title: String, updatedAt: Long = 100L) = ChatThread(
        id = id, projectId = "root-workspace", title = title,
        messages = listOf(user("$id-u", "问题 $id"), assistant("turn-$id", "回答 $id")),
        contextTrayVisible = false, createdAt = 1L, updatedAt = updatedAt, backend = AgentBackend.CLAUDE_CODE,
        remoteSessionId = "claude/$id", modelSource = ModelSource.OFFICIAL_LOGIN,
    )

    @Test fun 旧格式threads_json首次加载迁移为逐线程分片并保留备份() {
        val dir = File(temp.root, "state")
        dir.mkdirs()
        val legacy = listOf(thread("t1", "旧会话一", updatedAt = 100L), thread("t2", "旧会话二", updatedAt = 200L))
        val raw = ConversationCodec.encodeThreads(legacy)
        val legacyFile = File(dir, "threads.json")
        legacyFile.writeText(raw)

        val loaded = store(dir).load()
        assertEquals(setOf("t1", "t2"), loaded.map { it.id }.toSet())
        assertEquals("旧会话二", loaded.single { it.id == "t2" }.title)
        // 迁移后：旧文件变为备份，两个线程各有一个分片。
        assertFalse(legacyFile.exists())
        val backup = File(dir, "threads.json.migrated")
        assertTrue(backup.isFile)
        assertEquals(raw, backup.readText())
        val shards = File(dir, "threads").listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals(2, shards.size)
        // 再次加载（含新实例）结果一致，且不会重复迁移。
        val again = store(dir).load()
        assertEquals(loaded, again)
        assertEquals(raw, backup.readText())
        assertTrue(legacyFile.readTextOrNull() == null)
    }

    @Test fun 旧格式里单条损坏只跳过损坏条目其余照常迁移() {
        val dir = File(temp.root, "state")
        dir.mkdirs()
        val array = JSONArray()
            .put(ConversationCodec.threadToJson(thread("t1", "保留一")))
            .put("这不是一个线程对象")
            .put(ConversationCodec.threadToJson(thread("t2", "保留二", updatedAt = 300L)))
        File(dir, "threads.json").writeText(array.toString())

        val loaded = store(dir).load()
        assertEquals(setOf("t1", "t2"), loaded.map { it.id }.toSet())
        assertTrue(File(dir, "threads.json.migrated").isFile)
    }

    @Test fun 有效分片优先且旧文件可补齐缺失或损坏的线程() {
        val dir = File(temp.root, "state")
        val store = store(dir)
        val current = thread("t1", "分片里的新标题", updatedAt = 500L)
        assertTrue(store.saveThread(current))
        // 旧文件里：t1 是旧版本，t2 只在旧文件里。
        val legacy = listOf(thread("t1", "旧文件里的旧标题", updatedAt = 100L), thread("t2", "只在旧文件", updatedAt = 50L))
        File(dir, "threads.json").writeText(ConversationCodec.encodeThreads(legacy))
        val loaded = store.load()
        assertEquals("分片里的新标题", loaded.single { it.id == "t1" }.title)
        assertEquals("只在旧文件", loaded.single { it.id == "t2" }.title)
        assertFalse(File(dir, "threads.json").exists())
    }

    @Test fun 损坏的分片可回退到旧文件里的副本恢复() {
        val dir = File(temp.root, "state")
        val store = store(dir)
        assertTrue(store.saveThread(thread("t1", "好版本", updatedAt = 100L)))
        val shard = File(dir, "threads").listFiles()!!.single { it.name.endsWith(".json") }
        shard.writeText("{这不是 JSON")
        // 旧文件里有同一线程的副本（例如上次迁移写完分片但还没删旧文件时崩溃）。
        File(dir, "threads.json").writeText(ConversationCodec.encodeThreads(listOf(thread("t1", "旧文件副本", updatedAt = 90L))))
        val loaded = store.load()
        assertEquals("旧文件副本", loaded.single().title)
        // 缺失/损坏的分片被旧副本补写回来，后续加载仍能读到。
        assertEquals("旧文件副本", store(dir).load().single().title)
    }

    @Test fun 单线程保存不重写其它线程分片() {
        val dir = File(temp.root, "state")
        val store = store(dir)
        val t1 = thread("t1", "线程一")
        val t2 = thread("t2", "线程二")
        assertTrue(store.saveThread(t1))
        assertTrue(store.saveThread(t2))
        val files = File(dir, "threads").listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals(2, files.size)
        val fileByTitle = files.associateBy { f -> ConversationCodec.decodeThread(f.readText())!!.title }
        val untouched = fileByTitle.getValue("线程二")
        val untouchedContent = untouched.readText()
        val untouchedStamp = untouched.lastModified()
        Thread.sleep(30)

        assertTrue(store.saveThread(t1.copy(title = "线程一改名")))
        assertEquals(untouchedContent, untouched.readText())
        assertEquals(untouchedStamp, untouched.lastModified())
        val changed = fileByTitle.getValue("线程一")
        assertEquals("线程一改名", ConversationCodec.decodeThread(changed.readText())!!.title)
        assertEquals(setOf("线程一改名", "线程二"), store.load().map { it.title }.toSet())
    }

    @Test fun 损坏文件不影响其它线程读取也不被保存覆盖() {
        val dir = File(temp.root, "state")
        val store = store(dir)
        assertTrue(store.saveThread(thread("t1", "线程一")))
        assertTrue(store.saveThread(thread("t2", "线程二")))
        val shards = File(dir, "threads")
        val brokenUnknown = File(shards, "zzz-broken.json").apply { writeText("{坏文件") }
        val t2File = shards.listFiles()!!.first { f -> f.readTextOrNull()?.contains("线程二") == true }
        t2File.writeText("截断的半个对象")
        assertTrue(File(shards, "aaa-broken.json").apply { writeText("") }.isFile)

        val loaded = store.load()
        assertEquals(listOf("线程一"), loaded.map { it.title })
        // 写新线程/新版本时不会覆盖或删除损坏文件。
        assertTrue(store.saveThread(thread("t3", "线程三")))
        assertTrue(store.saveThread(thread("t1", "线程一改")))
        assertEquals("{坏文件", brokenUnknown.readText())
        assertEquals("截断的半个对象", t2File.readText())
        assertEquals(setOf("线程一改", "线程三"), store.load().map { it.title }.toSet())
    }

    @Test fun 分片往返一致含有序块与全部线程字段() {
        val dir = File(temp.root, "state")
        val store = store(dir)
        val original = thread("agent-claude/session:1/中文", "带/斜杠与中文的线程", updatedAt = 777L)
        assertTrue(store.saveThread(original))
        val files = File(dir, "threads").listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals(1, files.size)
        // 文件名安全：不含路径分隔符，且落在 threads 目录下。
        assertFalse(files.single().name.contains('/'))
        val restored = store(dir).load().single()
        assertEquals(original, restored)
        assertEquals(listOf("r:a1:1", "tool:c1", "t:a2:1"), restored.messages[1].blocks.map { it.id })
        assertEquals("anchor-agent-claude/session:1/中文-u", restored.messages[0].nativeAnchor)
        assertEquals("assistant-turn-agent-claude/session:1/中文", restored.messages[1].nativeAnchor)
        assertEquals(12L, restored.messages[1].inputTokens)
        assertEquals(34L, restored.messages[1].outputTokens)
    }

    @Test fun 草稿不落盘规则保持且发送过消息的线程正常保存() {
        val dir = File(temp.root, "state")
        val store = store(dir)
        val freshDraft = ChatThread(id = "draft-fresh", projectId = "p1", title = "新对话", backend = AgentBackend.CLAUDE_CODE)
        val preparedDraft = freshDraft.copy(id = "draft-prepared", prepared = true, remoteSessionId = "claude/temp")
        val sent = freshDraft.copy(id = "draft-sent", messages = listOf(user("sent-u", "已发送")))
        val formal = ChatThread(id = "agent-claude-1", projectId = "p1", title = "正式", messages = listOf(user("f-u", "你好")))
        assertTrue(freshDraft.isDraft)
        assertFalse("分叉和回退在历史到达前仍是正式会话", freshDraft.copy(remoteSessionId = "claude/branch").isDraft)
        assertTrue(preparedDraft.isDraft)
        assertFalse(sent.isDraft)
        assertFalse(formal.isDraft)
        assertEquals(listOf("draft-sent", "agent-claude-1"), ThreadPersistPlanner.persistable(listOf(freshDraft, preparedDraft, sent, formal)).map { it.id })

        store.save(listOf(freshDraft, preparedDraft, sent, formal))
        val files = File(dir, "threads").listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals(2, files.size)
        assertEquals(setOf("draft-sent", "agent-claude-1"), store.load().map { it.id }.toSet())
    }

    @Test fun 增量计划只写变化线程并清理已删除的线程() {
        val t1 = thread("t1", "一")
        val t2 = thread("t2", "二")
        val t3 = thread("t3", "三")
        val baseline = listOf(t1, t2).associateBy { it.id }

        // 没有任何变化（同一实例或等值副本）：不写也不删。
        val idle = ThreadPersistPlanner.plan(baseline, listOf(t1, t2.copy()))
        assertTrue(idle.writes.isEmpty())
        assertTrue(idle.deletes.isEmpty())

        // 只改 t2：只写 t2。
        val changed = t2.copy(title = "二改")
        val single = ThreadPersistPlanner.plan(baseline, listOf(t1, changed))
        assertEquals(listOf("t2"), single.writes.map { it.id })
        assertTrue(single.deletes.isEmpty())

        // 新增 t3、移除 t1：只写 t3、只删 t1，未变的 t2 不参与。
        val added = ThreadPersistPlanner.plan(baseline, listOf(t2, t3))
        assertEquals(listOf("t3"), added.writes.map { it.id })
        assertEquals(listOf("t1"), added.deletes)

        // 空草稿不进入写入列表。
        val draft = ChatThread(id = "draft-x", projectId = "p1", title = "新对话")
        val withDraft = ThreadPersistPlanner.plan(baseline, listOf(t1, t2, draft))
        assertTrue(withDraft.writes.isEmpty())
        assertTrue(withDraft.deletes.isEmpty())
    }

    @Test fun 整份保存兼容接口会清理已移除的旧分片() {
        val dir = File(temp.root, "state")
        val store = store(dir)
        store.save(listOf(thread("t1", "一"), thread("t2", "二")))
        assertEquals(setOf("t1", "t2"), store.load().map { it.id }.toSet())
        store.save(listOf(thread("t2", "二改")))
        assertEquals(listOf("t2"), store.load().map { it.id })
        assertEquals(1, File(dir, "threads").listFiles()!!.count { it.name.endsWith(".json") })
    }

    private fun File.readTextOrNull(): String? = runCatching { if (isFile) readText() else null }.getOrNull()
}
