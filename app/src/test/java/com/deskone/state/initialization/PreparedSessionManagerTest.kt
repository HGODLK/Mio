package com.deskone.state.initialization

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ModelSource
import com.deskone.core.model.ModelSourceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryKeyStore(initial: Set<String> = emptySet()) : PreparedKeyStore {
    var saved: Set<String> = initial.toSet()
        private set
    var writes = 0
    override fun load(): Set<String> = saved
    override fun save(keys: Set<String>) { saved = keys.toSet(); writes++ }
}

class PreparedSessionManagerTest {
    private val official = ModelSourceRef(ModelSource.OFFICIAL_LOGIN)

    private fun session(thread: String, key: String? = null, source: ModelSourceRef = official) =
        PreparedSession(threadId = thread, projectId = "p1", backend = AgentBackend.CLAUDE_CODE, source = source, remoteKey = key)

    @Test fun 同一时刻只保留一个预备会话并返回被替换者() {
        val manager = PreparedSessionManager(MemoryKeyStore())
        assertNull(manager.put(session("draft-1", "claude/a")))
        assertEquals("draft-1", manager.currentFor("draft-1")?.threadId)
        val replaced = manager.put(session("draft-2", "claude/b"))
        assertEquals("claude/a", replaced?.remoteKey)
        assertEquals(1, manager.count())
        assertNull(manager.currentFor("draft-1"))
    }

    @Test fun 远端key持久化并在提升时移除避免误回收正式会话() {
        val store = MemoryKeyStore()
        val manager = PreparedSessionManager(store)
        manager.put(session("draft-1"))
        assertFalse(manager.hasRemote("draft-1"))
        assertTrue(manager.attachRemote("draft-1", "claude/s1"))
        assertTrue("claude/s1" in store.saved)
        assertTrue("claude/s1" in manager.excludedKeys())
        val promoted = manager.promote("draft-1")
        assertEquals("claude/s1", promoted?.remoteKey)
        assertNull(manager.snapshot())
        assertFalse("claude/s1" in manager.excludedKeys())
        assertTrue(store.saved.isEmpty())
    }

    @Test fun 冷启动遗留标记保留到主机确认回收后才清除() {
        val store = MemoryKeyStore(setOf("claude/stale-1", "claude/stale-2"))
        val manager = PreparedSessionManager(store)
        assertEquals(setOf("claude/stale-1", "claude/stale-2"), manager.staleKeys().toSet())
        assertTrue("claude/stale-1" in manager.excludedKeys())
        manager.forgetKey("claude/stale-1")
        assertEquals(listOf("claude/stale-2"), manager.staleKeys())
        // 只是连接重建：内存登记清掉，但持久 key 留待核对。
        manager.put(session("draft-9", "claude/new"))
        manager.clearActive()
        assertNull(manager.snapshot())
        assertTrue("claude/new" in manager.staleKeys())
    }

    @Test fun 不同来源替换视为不同会话且释放登记不清持久标记() {
        val store = MemoryKeyStore()
        val manager = PreparedSessionManager(store)
        val provider = ModelSourceRef(ModelSource.PROVIDER, "relay-a", "Relay A")
        manager.put(session("draft-1", "claude/a", official))
        val replaced = manager.put(session("draft-1", "claude/b", provider))
        assertEquals("claude/a", replaced?.remoteKey)
        assertEquals(provider, manager.snapshot()?.source)
        val removed = manager.remove("draft-1")
        assertEquals("claude/b", removed?.remoteKey)
        assertTrue("claude/b" in manager.excludedKeys())
    }

    private fun PreparedSessionManager.count(): Int = if (snapshot() == null) 0 else 1
}
