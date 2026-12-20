package com.deskone.data.workspace

import com.deskone.state.nativeTitle
import org.junit.Assert.*
import org.junit.Test

class DirectWorkspaceTest {
    @Test fun storageRoots() {
        val root = "/storage/emulated/0"
        assertEquals("/storage/055F-3837/MusicOne", volumeDirectory("055F-3837:MusicOne", root)?.replace('\\', '/'))
        assertEquals("$root/Download/示例", volumeDirectory("primary:Download/示例", root)?.replace('\\', '/'))
        assertNull(volumeDirectory("primary:../escape", root))
        assertNull(volumeDirectory("cloud:sample", root))
        val uuid = "41217664-9172-527a-b3d5-edabb50a7d69"
        assertNull(volumeDirectory("$uuid:测试", root))
        assertEquals("/storage/card/测试", volumeDirectory("$uuid:测试", root,
            mapOf(uuid to "/storage/card"))?.replace('\\', '/'))
        assertNull(volumeDirectory("primary:Android/data/other", root))
    }

    @Test fun readsSourceAndRejectsBinary() {
        for (ext in "clj asm erl ex hs jl m pl ps1 r scala swift lua rb groovy tsx".split(" ")) {
            assertTrue(WorkspaceScanner.isTextPath("hello.$ext"))
        }
        val text = "(println \"你好\")"
        assertEquals(text, WorkspaceScanner.decodeText(text.toByteArray()))
        assertNull(WorkspaceScanner.decodeText(byteArrayOf(0,1,2)))
        assertNull(WorkspaceScanner.decodeText(byteArrayOf(-1,-2)))
    }

    @Test fun ignoresPlaceholderTitles() {
        assertNull(nativeTitle("新对话"))
        assertNull(nativeTitle("  "))
        assertEquals("原生标题", nativeTitle(" 原生标题 "))
    }
}
