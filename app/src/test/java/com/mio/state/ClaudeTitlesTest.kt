package com.mio.state

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ClaudeTitlesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun readsMatchingNativeTitleAcrossWorkspaceMigration() {
        val file = temp.newFolder("-root-workspaces-old").resolve("abc.jsonl")
        file.writeText("x".repeat(140000) + "\n" + """
            {"type":"ai-title","sessionId":"abc","aiTitle":"测试工作区问候"}
            {"type":"ai-title","sessionId":"other","aiTitle":"错误标题"}
            {"type":"ai-title",
        """.trimIndent())
        assertEquals(mapOf("abc" to "测试工作区问候"), readClaudeTitles(temp.root, setOf("abc", "../abc", "other")))
        file.appendText("\n" + """{"type":"custom-title","sessionId":"abc","customTitle":"手动标题"}""")
        assertEquals("手动标题", readClaudeTitles(temp.root, setOf("abc"))["abc"])
    }
}
