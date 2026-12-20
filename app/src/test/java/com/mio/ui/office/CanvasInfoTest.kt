package com.mio.ui.office

import org.junit.Assert.*
import org.junit.Test

class CanvasInfoTest {
    @Test fun pickerOnlyIncludesDocumentImages() {
        val file = java.io.File.createTempFile("pictures", ".pptx")
        try {
            java.util.zip.ZipOutputStream(file.outputStream()).use { out ->
                for (entry in listOf("ppt/media/image1.png", "ppt/media/movie.mp4", "docProps/thumbnail.jpeg")) {
                    out.putNextEntry(java.util.zip.ZipEntry(entry))
                    out.write(1)
                    out.closeEntry()
                }
            }
            assertEquals(listOf("ppt/media/image1.png"), embeddedImages(file))
        } finally { file.delete() }
    }

    @Test fun statusOnlyAppearsWithDocumentData() {
        assertNull(canvasInfo("null"))
        val sheet = canvasInfo("""["spreadsheet",1,2,false,["工作表1","汇总"]]""")!!
        assertEquals("汇总", sheet.names[sheet.index])
        assertTrue(canvasInfo("""["presentation",0,8,true,[]]""")!!.playing)
    }
}
