package com.deskone.ui.chat

import com.deskone.core.model.ChatMessage
import com.deskone.core.model.MessageRole
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PhoneDownloadTest {
    @get:Rule val root = TemporaryFolder()

    private fun paths(text: String) = DeliveryFiles.candidates(
        ChatMessage(id = "test", role = MessageRole.ASSISTANT, content = text), null,
    )

    @Test fun downloadLinkAndCodeReferToOnePhoneFile() {
        val path = "/sdcard/Download/一杯好咖啡的诞生.pptx"
        assertEquals(listOf(path), paths("[一杯好咖啡的诞生.pptx]($path) （`$path`）"))
        assertEquals(listOf(path), paths("目标路径：$path"))
        assertEquals(listOf(path), paths("/root/手机存储/Download/一杯好咖啡的诞生.pptx"))
    }

    @Test fun onlyWorkspacePathsUseRelativeNames() {
        assertEquals(listOf("docs/a.pdf", "out/b.md"),
            paths("/root/workspace/docs/a.pdf out/b.md /tmp/out/c.pdf https://host/docs/file.pdf /sdcard/DCIM/a.png"))
    }

    @Test fun verifyActualDownloadAndRejectEscapes() {
        val folder = root.newFolder("Download")
        val file = File(folder, "一杯 咖啡.pptx").apply { writeText("sample") }
        val path = "/sdcard/Download/${file.name}"
        assertEquals(listOf(path), paths("`$path`"))
        assertEquals(file.canonicalFile, PhoneDownload.resolve(path, root.root))
        assertNull(PhoneDownload.resolve("/sdcard/Download/missing.pdf", root.root))
        assertNull(PhoneDownload.relative("/sdcard/Download/../secret.pdf"))
        assertNull(PhoneDownload.relative("/storage/emulated/10/Download/a.pdf", "/storage/emulated/0"))
        assertEquals("a.pdf", PhoneDownload.relative("/storage/emulated/0/Download/a.pdf", "/storage/emulated/0"))
    }
}
