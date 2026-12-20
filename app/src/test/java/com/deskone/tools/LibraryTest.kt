package com.deskone.tools

import com.deskone.core.model.AgentBackend
import com.deskone.core.model.ChatThread
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val thread=ChatThread("t","p","测试",backend=AgentBackend.CODEX)
    @Test fun scopeAndBinding(){
        val rule=Entry(Kind.RULE,"规范","中文","p:p")
        assertTrue(rule.applies(thread))
        assertFalse(rule.applies(thread.copy(projectId="other")))
        assertTrue(rule.copy(scope="*").applies(thread))
        assertFalse(rule.copy(scope="t:another").applies(thread))
        assertEquals(rule,entries(JSONArray().put(rule.json()).toString()).single())
        val server=Server("test","https://example.invalid","p","codex")
        assertTrue(server.accepts(thread))
        assertFalse(server.accepts(thread.copy(backend=AgentBackend.ANTIGRAVITY)))
        assertFalse(server.copy(enabled=false).accepts(thread))
        assertFalse(server.accepts(thread.copy(projectId="other")))
    }

    @Test fun parametersAreLiteral(){
        val template="{{文件}} {{参数}} {{文件}}"
        assertEquals(listOf("文件","参数"),variables(template))
        assertEquals("{{参数}} 42 {{参数}}",fill(template,mapOf("文件" to "{{参数}}","参数" to "42")))
    }

    @Test fun backupFiltersCredentialFieldsAndBoundsInput(){
        val value="opaque-value"
        assertFalse(redact("api_key=$value password: $value Bearer $value").contains(value))
        assertEquals("ok","ok".byteInputStream().limitedText(2))
        assertTrue(runCatching { "abc".byteInputStream().limitedText(2) }.isFailure)
    }

    @Test fun streamableHandshakePaginationAndSession(){
        MockWebServer().use { mock ->
            mock.enqueue(MockResponse().addHeader("Mcp-Session-Id","session")
                .setBody("""{"id":1,"result":{"protocolVersion":"2025-03-26"}}"""))
            mock.enqueue(MockResponse().setResponseCode(202))
            mock.enqueue(MockResponse().addHeader("Content-Type","text/event-stream")
                .setBody("data: {\"id\":2,\"result\":{\"tools\":[{\"name\":\"one\"}],\"nextCursor\":\"page2\"}}\n\n"))
            mock.enqueue(MockResponse().setBody("""{"id":3,"result":{"tools":[{"name":"two"}]}}"""))
            val list=JSONArray(StreamClient(mock.url("/").toString(),null).list())
            assertEquals(2,list.length())
            mock.takeRequest()
            assertEquals("session",mock.takeRequest().getHeader("Mcp-Session-Id"))
            assertEquals("2025-03-26",mock.takeRequest().getHeader("MCP-Protocol-Version"))
            assertEquals("page2",JSONObject(mock.takeRequest().body.readUtf8()).getJSONObject("params").getString("cursor"))
        }
    }

    @Test fun patchIncludesHunksAndSkipsPrivateFiles() {
        val root = java.nio.file.Files.createTempDirectory("deskone-test").toFile()
        try {
            org.eclipse.jgit.api.Git.init().setDirectory(root).call().use { git ->
                val note = root.resolve("note.txt")
                note.writeText("before\n")
                git.add().addFilepattern("note.txt").call()
                git.commit().setAuthor("Test","test@example.invalid").setCommitter("Test","test@example.invalid")
                    .setMessage("初始化").call()
                note.writeText("after\n")
                root.resolve(".env").writeText("ignored")
                val patch = workspacePatch(root)
                assertTrue(patch.contains("@@"))
                assertTrue(patch.contains("-before\n+after"))
                assertFalse(patch.contains("ignored"))
                assertTrue(git.status().call().changed.isEmpty())
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
