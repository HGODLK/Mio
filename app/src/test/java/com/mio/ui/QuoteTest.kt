package com.mio.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.mio.state.exit.ExitDrafts
import com.mio.ui.chat.FileReferences
import com.mio.ui.chat.atomicReferenceEdit
import com.mio.ui.quote.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QuoteTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun 插入保留原文与光标() {
        val field = TextFieldValue("前面后面", TextRange(4))
        val dropped = insertReferences(field, listOf("@a.kt", "@b.kt"), 2)
        assertEquals("前面 @a.kt @b.kt 后面", dropped.text)
        assertEquals(dropped.text.length, dropped.selection.end)
        assertEquals(1, insertReferences(TextFieldValue("前面后面", TextRange(1)), listOf("@a.kt"), 2).selection.start)
        val typed = insertReferences(TextFieldValue("看 这个", TextRange(2)), listOf("@a.kt"))
        assertEquals("看 @a.kt 这个", typed.text); assertEquals(8, typed.selection.end)
    }

    @Test fun 落点不会拆开已有引用() {
        val result = insertReferences(TextFieldValue("@src/main.kt 好"), listOf("@b"), 5)
        assertEquals("@src/main.kt @b 好", result.text)
    }

    @Test fun 发送时展开快照且单项移除() {
        val a = QuoteStore.add("Main.kt:3-4", "src/Main.kt 第 3-4 行", "val a = \"```\"\n")
        val b = QuoteStore.add("终端 1", "终端 1 的输出", "ok")
        val draft = "看 $a 和 $b 谢谢"
        val sent = QuoteStore.expand(draft)
        assertTrue(sent.startsWith("看 [引用 1：Main.kt:3-4] 和 [引用 2：终端 1] 谢谢"))
        assertTrue(sent.contains("引用 1 · src/Main.kt 第 3-4 行\n````\nval a"))
        assertFalse(sent.contains("#q"))
        val left = removeQuote(draft, QuoteStore.used(draft).first().id)
        assertEquals("看 和 $b 谢谢", left)
        assertEquals("普通 @a.kt", QuoteStore.expand("普通 @a.kt"))
    }

    @Test fun 引用整体显示与删除() {
        val raw = "看 " + QuoteStore.add("Main.kt:3", "x", "y")
        val shown = FileReferences(Color.Blue).filter(AnnotatedString(raw)).text
        assertTrue(shown.text.endsWith("Main.kt:3"))
        assertEquals("Main.kt", shown.getStringAnnotations("file-icon", 0, shown.length).single().item)
        assertEquals("看 ", atomicReferenceEdit(TextFieldValue(raw), TextFieldValue(raw.dropLast(1), TextRange(raw.lastIndex))).text)
    }

    @Test fun 清理保留仍在草稿中的快照() {
        val kept = QuoteStore.add("保留", "x", "y"); val dropped = QuoteStore.add("丢弃", "x", "y")
        QuoteStore.trim(listOf(kept), recent = 0)
        assertEquals(1, QuoteStore.used(kept).size); assertTrue(QuoteStore.used(dropped).isEmpty())
    }

    @Test fun 退出草稿保存快照() {
        val text = QuoteStore.add("日志", "终端", "第一行\n第二行")
        val drafts = ExitDrafts(mapOf("t" to text), emptyList(), QuoteStore.used(text))
        assertEquals(drafts, ExitDrafts.decode(drafts.encode()))
        assertTrue(ExitDrafts.decode("{\"chats\":{},\"editors\":[]}").quotes.isEmpty())
    }

    @Test fun 敏感与截取() {
        val secret = "API_KEY=abcd1234efgh5678\nhello"
        assertNotEquals(secret, maskSecrets(secret)); assertTrue(maskSecrets(secret).endsWith("hello"))
        val long = "a".repeat(5000)
        assertEquals(long, maskSecrets(long))
        assertTrue(privatePath("app/.env")); assertTrue(privatePath("keystore.properties")); assertFalse(privatePath("src/key.kt"))
        assertEquals("b\nc", cutLines("a\nb\nc\nd\n", 2, 3)); assertEquals("d", cutLines("a\nb\nc\nd", 9, 9))
    }

    @Test fun 路径失效与跨项目() {
        val root = temp.newFolder(); root.resolve("a.kt").writeText("1"); root.resolve(".env").writeText("x")
        fun item(path: String, project: String = "p", guest: String? = "/root/ws") = QuoteItem.Path(project, "项目", root, guest, path, false, null)
        assertNotNull(checkQuote(item("没有.kt"), "p").second)
        checkQuote(item("a.kt"), "p").first!!.let { assertFalse(it.ask); assertEquals("@a.kt", it.token()) }
        assertTrue(checkQuote(item(".env"), "p").first!!.ask)
        checkQuote(item("a.kt", "q"), "p").first!!.let { assertTrue(it.ask); assertEquals("@/root/ws/a.kt", it.token()) }
        assertNotNull(checkQuote(item("a.kt", "q", null), "p").second)
    }
}
