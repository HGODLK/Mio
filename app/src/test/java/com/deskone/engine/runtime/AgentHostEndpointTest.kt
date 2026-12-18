package com.deskone.engine.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AgentHostEndpointTest {
    @Test fun readsHostJsonWithPidVersionAndNormalizedUrl() {
        val endpoint = AgentHostEndpointParser.fromHostJson(
            """{"v":1,"url":"http://127.0.0.1:41234","token":"abc_DEF-123","pid":987,"version":"0.1.0"}""",
        )
        assertNotNull(endpoint)
        assertEquals("http://127.0.0.1:41234", endpoint!!.baseUrl)
        assertEquals("abc_DEF-123", endpoint.token)
        assertEquals("Bearer abc_DEF-123", endpoint.bearer)
        assertEquals(987L, endpoint.pid)
        assertEquals("0.1.0", endpoint.version)
    }

    @Test fun rejectsIncompleteNonLoopbackOrCredentialBearingHostJson() {
        assertNull(AgentHostEndpointParser.fromHostJson("""{"url":"http://127.0.0.1:1"}"""))
        assertNull(AgentHostEndpointParser.fromHostJson("""{"url":"https://example.com","token":"abc"}"""))
        assertNull(AgentHostEndpointParser.fromHostJson("""{"url":"http://user:pass@127.0.0.1:1","token":"abc"}"""))
        assertNull(AgentHostEndpointParser.fromHostJson("""{"url":"http://127.0.0.1:1/?token=x","token":"abc"}"""))
        assertNull(AgentHostEndpointParser.fromHostJson("not json"))
    }

    @Test fun parsesStdoutLaunchUrlAndToken() {
        val line = "http://127.0.0.1:42317/?token=abc_DEF-123"
        assertEquals("abc_DEF-123", AgentHostEndpointParser.startupToken(line))
        assertEquals("http://127.0.0.1:42317", AgentHostEndpointParser.fromLaunchLine("listening $line")!!.baseUrl)
        assertNotNull(AgentHostEndpointParser.fromLaunchLine("http://localhost:4000/?token=v1.2"))
        assertNull(AgentHostEndpointParser.fromLaunchLine("http://127.0.0.1:42317/?token="))
        assertNull(AgentHostEndpointParser.fromLaunchLine("no url here"))
    }
}
