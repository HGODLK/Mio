package com.deskone.data.workspace

import com.deskone.core.model.OfficeDocument
import com.deskone.core.model.WorkspaceFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/** 图片/音频/视频预览的纯逻辑单测：分类、MIME、解析结果与文档列表筛选；不依赖 Android MediaPlayer。 */
class MediaPreviewSupportTest {
    @get:Rule val temp = TemporaryFolder()

    private fun touch(name: String, bytes: ByteArray = byteArrayOf(1, 2, 3, 4)): File =
        File(temp.root, name).apply {
            parentFile?.mkdirs()
            writeBytes(bytes)
        }

    @Test fun largeAudioIsAcceptedWithoutReadingBytesIntoMemory() {
        // 17MB 超过图片 16MB 的字节上限：音视频不设大小限制、不读入内存，只保存路径与元信息。
        val length = 17L * 1024 * 1024
        val file = File(temp.root, "超长录音.WAV")
        RandomAccessFile(file, "rw").use { it.setLength(length) }
        val document = OfficeParser.parse(file)
        assertTrue("大音频应解析为 OfficeDocument.Audio，实际 $document", document is OfficeDocument.Audio)
        val audio = document as OfficeDocument.Audio
        assertEquals("超长录音.WAV", audio.fileName)
        assertEquals(file.absolutePath, audio.absolutePath)
        assertEquals(length, audio.sizeBytes)
        assertEquals("audio/wav", audio.mimeType)
    }

    @Test fun everyDeclaredAudioExtensionParsesAsAudioWithAudioMime() {
        OfficeFileTypes.AUDIO_EXTENSIONS.forEach { extension ->
            // 用大写扩展名验证不区分大小写。
            val file = touch("样本.${extension.uppercase()}")
            val document = OfficeParser.parse(file)
            assertTrue("音频扩展名 .$extension 应识别为 Audio，实际 $document", document is OfficeDocument.Audio)
            val audio = document as OfficeDocument.Audio
            assertEquals(file.name, audio.fileName)
            assertEquals(file.absolutePath, audio.absolutePath)
            assertEquals(file.length(), audio.sizeBytes)
            assertTrue("音频 .$extension 应有 audio/ 开头的 MIME，实际 ${audio.mimeType}", audio.mimeType.startsWith("audio/"))
            assertTrue("音频 .$extension 的 MIME 不应回退为通配符", audio.mimeType != "*/*")
        }
    }

    @Test fun everyDeclaredVideoExtensionParsesAsVideoWithVideoMime() {
        OfficeFileTypes.VIDEO_EXTENSIONS.forEach { extension ->
            val file = touch("片段.${extension.uppercase()}")
            val document = OfficeParser.parse(file)
            assertTrue("视频扩展名 .$extension 应识别为 Video，实际 $document", document is OfficeDocument.Video)
            val video = document as OfficeDocument.Video
            assertEquals(file.name, video.fileName)
            assertEquals(file.absolutePath, video.absolutePath)
            assertEquals(file.length(), video.sizeBytes)
            assertTrue("视频 .$extension 应有 video/ 开头的 MIME，实际 ${video.mimeType}", video.mimeType.startsWith("video/"))
            assertTrue("视频 .$extension 的 MIME 不应回退为通配符", video.mimeType != "*/*")
        }
    }

    @Test fun mimeTypesCoverCommonAudioVideoAndLegacyDocuments() {
        val expected = mapOf(
            "歌曲.MP3" to "audio/mpeg",
            "录音.wav" to "audio/wav",
            "播客.m4a" to "audio/mp4",
            "流.aac" to "audio/aac",
            "电台.ogg" to "audio/ogg",
            "语音.opus" to "audio/ogg",
            "无损.flac" to "audio/flac",
            "铃声.mid" to "audio/midi",
            "录音笔.amr" to "audio/amr",
            "片段.mp4" to "video/mp4",
            "网页.webm" to "video/webm",
            "电影.mkv" to "video/x-matroska",
            "拍摄.mov" to "video/quicktime",
            "短片.3gp" to "video/3gpp",
            "旧片.m4v" to "video/mp4",
            "蓝光.m2ts" to "video/mp2t",
            "老片.avi" to "video/x-msvideo",
            "笔记.md" to "text/markdown",
            "数据.csv" to "text/csv",
            "手册.pdf" to "application/pdf",
            "表格.xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "文档.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "演示.pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "旧文档.doc" to "application/msword",
            "封面.PNG" to "image/png",
            "照片.jpeg" to "image/jpeg",
            "插画.webp" to "image/webp",
            "动图.gif" to "image/gif",
            "位图.bmp" to "image/bmp",
        )
        expected.forEach { (name, mime) -> assertEquals(name, mime, OfficeFileTypes.mimeTypeOf(name)) }
        assertEquals("未知扩展名保持通配符，交给系统选择器处理", "*/*", OfficeFileTypes.mimeTypeOf("压缩包.zip"))
        assertEquals("*/*", OfficeFileTypes.mimeTypeOf("没有扩展名"))
    }

    @Test fun classificationIsCaseInsensitiveAndRejectsUnsupportedTypes() {
        assertEquals("mp3", OfficeFileTypes.extensionOf("音乐/歌曲.MP3"))
        assertEquals("", OfficeFileTypes.extensionOf("README"))
        assertEquals("mp3", OfficeFileTypes.extensionOf("资料.v2/歌曲.mp3"))
        assertEquals("", OfficeFileTypes.extensionOf("资料.v2/README"))
        assertEquals(OfficeFileKind.AUDIO, OfficeFileTypes.kindOf("音乐/歌曲.Mp3"))
        assertEquals(OfficeFileKind.VIDEO, OfficeFileTypes.kindOf("视频/片段.MP4"))
        assertEquals(OfficeFileKind.IMAGE, OfficeFileTypes.kindOf("图片/封面.PNG"))
        assertEquals(OfficeFileKind.MARKDOWN, OfficeFileTypes.kindOf("说明.md"))
        assertEquals(OfficeFileKind.TEXT, OfficeFileTypes.kindOf("日志.log"))
        assertEquals(OfficeFileKind.CSV, OfficeFileTypes.kindOf("表格.tsv"))
        assertEquals(OfficeFileKind.SPREADSHEET, OfficeFileTypes.kindOf("表格.xlsx"))
        assertEquals(OfficeFileKind.DOCX, OfficeFileTypes.kindOf("文档.docx"))
        assertEquals(OfficeFileKind.PPTX, OfficeFileTypes.kindOf("演示.pptx"))
        assertEquals(OfficeFileKind.PDF, OfficeFileTypes.kindOf("手册.pdf"))
        assertEquals(OfficeFileKind.LEGACY_OFFICE, OfficeFileTypes.kindOf("旧表.xls"))
        // .ts 与 TypeScript 源码冲突时优先保留原有文本预览行为，不当作视频。
        assertEquals(OfficeFileKind.TEXT, OfficeFileTypes.kindOf("src/index.ts"))
        assertFalse(OfficeFileTypes.isListed("src/index.ts"))
        assertEquals("text/plain", OfficeFileTypes.mimeTypeOf("src/index.ts"))
        assertEquals(OfficeFileKind.UNSUPPORTED, OfficeFileTypes.kindOf("矢量.svg"))
        assertEquals(OfficeFileKind.UNSUPPORTED, OfficeFileTypes.kindOf("压缩包.zip"))
        assertEquals(OfficeFileKind.UNSUPPORTED, OfficeFileTypes.kindOf("无扩展名"))
    }

    @Test fun typeScriptTsFilesStillPreviewAsTextInsteadOfVideo() {
        val file = touch("index.ts", "const answer = 42".toByteArray())
        val document = OfficeParser.parse(file)
        assertTrue("TypeScript 的 .ts 应继续按文本预览，实际 $document", document is OfficeDocument.Text)
        assertEquals("const answer = 42", (document as OfficeDocument.Text).source)
        assertFalse(OfficeFileTypes.isListed("src/index.ts"))
        assertEquals("text/plain", OfficeFileTypes.mimeTypeOf("src/index.ts"))
    }

    @Test fun supportedExtensionSetsAreDisjointAndAllHaveDedicatedMime() {
        assertEquals(emptySet<String>(), OfficeFileTypes.AUDIO_EXTENSIONS intersect OfficeFileTypes.VIDEO_EXTENSIONS)
        assertEquals(emptySet<String>(), OfficeFileTypes.AUDIO_EXTENSIONS intersect OfficeFileTypes.IMAGE_EXTENSIONS)
        assertEquals(emptySet<String>(), OfficeFileTypes.VIDEO_EXTENSIONS intersect OfficeFileTypes.IMAGE_EXTENSIONS)
        (OfficeFileTypes.IMAGE_EXTENSIONS + OfficeFileTypes.AUDIO_EXTENSIONS + OfficeFileTypes.VIDEO_EXTENSIONS).forEach { extension ->
            val mime = OfficeFileTypes.mimeTypeOf("样本.$extension")
            assertTrue(".$extension 缺少明确 MIME", mime != "*/*" && mime.contains('/'))
            assertTrue(".$extension 应属于工作台列表", OfficeFileTypes.isListed("样本.$extension"))
        }
    }

    @Test fun listedFilterKeepsOrderDropsDirectoriesAndUnsupportedFiles() {
        val listed = listOf(
            "笔记.md", "说明.txt", "数据.csv", "表.xlsx", "文档.docx", "演示.pptx", "手册.pdf",
            "旧版.doc", "旧表.xls", "旧稿.ppt", "照片.JPG", "图.webp", "动图.gif",
            "音频.mp3", "播客.opus", "无损.flac", "视频.MP4", "网页.webm", "录像.mkv", "手机.3gp",
        )
        listed.forEach { assertTrue("$it 应被文档工作台列出", OfficeFileTypes.isListed(it)) }
        listOf("源码.kt", "配置.json", "矢量.svg", "压缩包.zip", "二进制.bin", "无扩展名").forEach {
            assertFalse("$it 不应被文档工作台列出", OfficeFileTypes.isListed(it))
        }
        val files = listOf(
            WorkspaceFile("docs", isDirectory = true),
            WorkspaceFile("docs/手册.pdf"),
            WorkspaceFile("media/封面.PNG"),
            WorkspaceFile("media/背景音乐.mp3"),
            WorkspaceFile("media/演示.mp4"),
            WorkspaceFile("src/Main.kt"),
            WorkspaceFile("assets/logo.svg"),
            WorkspaceFile("assets/archive.zip"),
            WorkspaceFile("old/方案.doc"),
            WorkspaceFile("media/空目录", isDirectory = true),
            WorkspaceFile("media/notes.txt"),
        )
        assertEquals(
            listOf("docs/手册.pdf", "media/封面.PNG", "media/背景音乐.mp3", "media/演示.mp4", "old/方案.doc", "media/notes.txt"),
            OfficeFileTypes.filterListed(files).map { it.relativePath },
        )
    }

    @Test fun unsupportedFormatsAreRejectedWithExplicitReasons() {
        val svg = OfficeParser.parse(touch("矢量.svg")) as OfficeDocument.Unsupported
        assertTrue("应说明不支持 .svg 图片：${svg.message}", svg.message.contains(".svg") && svg.message.contains("暂不支持"))
        val heic = OfficeParser.parse(touch("照片.heic")) as OfficeDocument.Unsupported
        assertTrue("应说明不支持 .heic 图片：${heic.message}", heic.message.contains(".heic") && heic.message.contains("暂不支持"))
        val zip = OfficeParser.parse(touch("压缩包.zip")) as OfficeDocument.Unsupported
        assertTrue("未知扩展名应给出明确提示：${zip.message}", zip.message.contains("该文件类型暂不支持端内预览") && zip.message.contains(".zip"))
        val noExtension = OfficeParser.parse(touch("README")) as OfficeDocument.Unsupported
        assertTrue("缺少扩展名应给出明确提示：${noExtension.message}", noExtension.message.contains("缺少扩展名"))
        val legacy = OfficeParser.parse(touch("旧版.xls")) as OfficeDocument.Unsupported
        assertTrue(legacy.message.contains("旧版 Office"))
    }

    @Test fun emptyMissingAndDirectoryMediaAreRejectedWithoutCrash() {
        val empty = touch("空录音.mp3", ByteArray(0))
        assertTrue((OfficeParser.parse(empty) as OfficeDocument.Unsupported).message.contains("文件为空"))
        val emptyVideo = touch("空视频.mp4", ByteArray(0))
        assertTrue((OfficeParser.parse(emptyVideo) as OfficeDocument.Unsupported).message.contains("文件为空"))
        val directory = File(temp.root, "专辑.mp3").apply { mkdirs() }
        assertTrue((OfficeParser.parse(directory) as OfficeDocument.Unsupported).message.contains("文件不存在"))
        val missingAudio = OfficeParser.parse(File(temp.root, "不存在.mp3")) as OfficeDocument.Unsupported
        assertTrue(missingAudio.message.contains("文件不存在"))
        val missingVideo = OfficeParser.parse(File(temp.root, "不存在.mp4")) as OfficeDocument.Unsupported
        assertTrue(missingVideo.message.contains("文件不存在"))
    }

    @Test fun imagesStillParseAsImageDocuments() {
        OfficeFileTypes.IMAGE_EXTENSIONS.forEach { extension ->
            val file = touch("图片.${extension.uppercase()}")
            val document = OfficeParser.parse(file)
            assertTrue("图片 .$extension 应继续解析为 Image，实际 $document", document is OfficeDocument.Image)
            assertEquals(file.name, (document as OfficeDocument.Image).fileName)
            assertEquals(file.length(), document.bytes.size.toLong())
        }
    }
}
