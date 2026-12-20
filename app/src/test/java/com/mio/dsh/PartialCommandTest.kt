package com.mio.dsh

import org.junit.Assert.assertEquals
import org.junit.Test

class PartialCommandTest {
    @Test fun readsHeredocBeforeJsonIsComplete() {
        assertEquals("cat > /tmp/build_ppt.py", partialCommand("""{"command":"cat > /tmp/build_ppt.py\nprint("""))
        assertEquals("echo \"hello\"", partialCommand("""{"cmd":"echo \"hello\"","other":1}"""))
        assertEquals("", partialCommand("""{"description":"cat"}"""))
    }
}
