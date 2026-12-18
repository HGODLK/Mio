package com.deskone.data.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class WorkspaceScannerTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun rootDirectFilesAreIncludedUnlikeOldWalkTopDownBug() {
        val root = temp.newFolder("workspace")
        File(root, "高效沟通的艺术.pptx").writeBytes(ByteArray(32) { 1 })
        File(root, "make_ppt.py").writeText("print('ok')")
        val files = WorkspaceScanner.scan(root)
        assertEquals(setOf("高效沟通的艺术.pptx", "make_ppt.py"), files.map { it.relativePath }.toSet())
        assertEquals(32L, files.first { it.relativePath.endsWith("pptx") }.sizeBytes)
        assertTrue(files.first { it.relativePath.endsWith("py") }.editable)
    }

    @Test fun nestedDirectoriesEmptyDirsAndChineseSpacesAreListed() {
        val root = temp.newFolder("workspace")
        val nested = File(root, "资料/会议 记录/2026")
        nested.mkdirs()
        File(nested, "最终 版本.md").writeText("# 你好")
        File(root, "空目录").mkdirs()
        val files = WorkspaceScanner.scan(root)
        assertTrue(files.any { it.relativePath == "资料/会议 记录/2026/最终 版本.md" && !it.isDirectory })
        assertTrue(files.any { it.isDirectory && it.relativePath == "资料/会议 记录/2026" })
        assertTrue(files.any { it.isDirectory && it.relativePath == "空目录" })
        val children = WorkspaceScanner.listChildren(root, "空目录")
        assertTrue(children.isEmpty())
        assertEquals(setOf("资料", "空目录"), WorkspaceScanner.listChildren(root).filter { it.isDirectory }.map { it.relativePath }.toSet())
    }

    @Test fun skipDirsHiddenArtifactsAndSymlinksAreHandledSafely() {
        val root = temp.newFolder("workspace")
        File(root, "src").mkdirs(); File(root, "src/A.kt").writeText("class A")
        File(root, "node_modules/pkg").mkdirs(); File(root, "node_modules/pkg/big.js").writeText("x")
        File(root, "build/out").mkdirs(); File(root, "build/out/x.txt").writeText("x")
        File(root, ".git/objects").mkdirs(); File(root, ".git/HEAD").writeText("ref")
        File(root, ".gitignore").writeText("build/")
        File(root, ".hidden.txt").writeText("hidden")
        val files = WorkspaceScanner.scan(root).map { it.relativePath }
        assertTrue("src/A.kt" in files)
        assertTrue(".hidden.txt" in files)
        assertFalse(files.any { it.startsWith("node_modules/") || it.startsWith("build/") || it.startsWith(".git/") })
        assertNull(WorkspaceScanner.outside(root, "../escape.txt"))
        assertNull(WorkspaceScanner.outside(root, "src/../../escape.txt"))
    }

    @Test fun symlinkDirectoryLoopDoesNotRecurseOrEscape() {
        val root = temp.newFolder("workspace")
        File(root, "real").mkdirs()
        File(root, "real/file.txt").writeText("ok")
        val link = File(root, "real/loop").toPath()
        val created = runCatching { Files.createSymbolicLink(link, root.toPath()) }.isSuccess
        val files = WorkspaceScanner.scan(root).map { it.relativePath }
        assertTrue("real/file.txt" in files)
        assertFalse(files.any { it.startsWith("real/loop/") })
        if (!created) {
            // Windows 无权限创建符号链接时，仍验证扫描本身可重复运行且不会重复条目。
            assertEquals(files.size, files.distinct().size)
        }
    }

    @Test fun changedFilesAndNewFilesAreSeenOnNextScan() {
        val root = temp.newFolder("workspace")
        val file = File(root, "notes.md"); file.writeText("v1")
        assertEquals(1, WorkspaceScanner.scan(root).size)
        file.writeText("version two")
        assertEquals(11L, WorkspaceScanner.scan(root).single().sizeBytes)
        File(root, "new.txt").writeText("new")
        assertEquals(setOf("notes.md", "new.txt"), WorkspaceScanner.scan(root).map { it.relativePath }.toSet())
    }
}
