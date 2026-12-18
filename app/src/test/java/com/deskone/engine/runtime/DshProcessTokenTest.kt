package com.deskone.engine.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DshProcessTokenTest {
    @Test fun extractsTokenFromLaunchLogUrl() {
        val line = "DSH ready: http://127.0.0.1:3080/?token=abc_DEF-123.~%20 console"
        assertEquals("abc_DEF-123.~%20", DshProcess.startupToken(line))
    }

    @Test fun acceptsQueryAndFragmentSeparatorsAndNoFalsePositive() {
        assertEquals("v1.2", DshProcess.startupToken("open https://localhost:4000/path?x=1&token=v1.2"))
        assertEquals("frag", DshProcess.startupToken("https://127.0.0.1:9000/#token=frag"))
        assertNull(DshProcess.startupToken("no launch url in this line"))
        assertNull(DshProcess.startupToken("http://127.0.0.1:3080/?token="))
    }
}
