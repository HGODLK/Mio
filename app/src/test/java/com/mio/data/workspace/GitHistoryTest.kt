package com.mio.data.workspace

import java.io.File
import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitHistoryTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var root: File
    private lateinit var git: Git
    private val history get() = GitHistory(root)
    private val review get() = ChangeReview(root)

    @Before fun open() {
        root = temp.newFolder()
        git = Git.init().setDirectory(root).setInitialBranch("main").call()
        git.repository.config.apply { setString("core", null, "autocrlf", "false"); save() }
    }

    private fun commit(message: String, vararg files: Pair<String, String?>): String {
        files.forEach { (name, text) -> File(root, name).let { if (text == null) it.delete() else { it.parentFile!!.mkdirs(); it.writeText(text) } } }
        git.add().addFilepattern(".").call(); git.add().setUpdate(true).addFilepattern(".").call()
        return git.commit().setMessage(message).setAuthor("t", "t@local").setCommitter("t", "t@local").call().name
    }

    @Test fun 历史分页与差异() {
        assertTrue(history.log(10).commits.isEmpty())
        val first = commit("一", "a.txt" to "1\n", "dir/b.txt" to "b\n")
        val second = commit("二", "a.txt" to "2\n", "dir/b.txt" to null)
        commit("三", "c.txt" to "c\n")
        val page = history.log(2)
        assertTrue(page.more)
        assertEquals(listOf("三", "二"), page.commits.map { it.subject })
        assertEquals(listOf("main"), page.commits.first().labels)
        assertEquals(listOf(CommitFile("a.txt", 'M'), CommitFile("dir/b.txt", 'D')), history.changed(second))
        assertEquals(2, history.changed(first).count { it.code == 'A' })
        assertEquals(3, history.changed(git.repository.resolve("HEAD").name, first).size)
        assertEquals(listOf("dir", "a.txt"), history.tree(first, "").map { it.path })
        assertEquals("dir/b.txt", history.tree(first, "dir").single().path)
        assertEquals("1\n", history.view(second, "a.txt").patch!!.before!!.text)
    }

    @Test fun 提交图合并与分叉() {
        fun node(id: String, vararg parents: String) = CommitNode(id, parents.toList(), "", "", 0, "", "")
        val rows = layoutGraph(listOf(node("m", "a", "b"), node("b", "r"), node("a", "r"), node("r")))
        assertEquals(listOf(0, 1), rows[0].bottom)
        assertEquals(1, rows[1].lane); assertEquals(listOf(0), rows[1].through)
        assertEquals(0, rows[2].lane)
        assertTrue(rows[3].bottom.isEmpty())
        assertEquals(1, rows[3].top.size)
    }

    @Test fun 切换分支不覆盖本地修改() {
        commit("一", "a.txt" to "1\n", "b.txt" to "b\n")
        history.createBranch("dev", null)
        assertThrows(IllegalArgumentException::class.java) { history.createBranch("dev", null) }
        assertThrows(IllegalArgumentException::class.java) { history.createBranch("a b", null) }
        commit("二", "a.txt" to "2\n")
        File(root, "a.txt").writeText("本地\n")
        val blocked = history.switchImpact("dev", emptySet())
        assertEquals(listOf("a.txt"), blocked.blocked)
        assertThrows(IllegalStateException::class.java) { history.switchBranch("dev", blocked.token, emptySet()) }
        assertEquals("本地\n", File(root, "a.txt").readText())
        File(root, "a.txt").writeText("2\n")
        assertEquals(listOf("a.txt"), history.switchImpact("dev", setOf("a.txt")).blocked)
        // 不受影响的文件允许带着修改切换。
        File(root, "b.txt").writeText("改\n")
        history.switchBranch("dev", history.switchImpact("dev", emptySet()).token, emptySet())
        assertEquals("dev", git.repository.branch)
        assertEquals("1\n", File(root, "a.txt").readText()); assertEquals("改\n", File(root, "b.txt").readText())
    }

    @Test fun 反向提交保留历史与无关修改() {
        commit("一", "a.txt" to "1\n", "b.txt" to "b\n")
        val second = commit("二", "a.txt" to "2\n")
        commit("三", "c.txt" to "c\n")
        File(root, "b.txt").writeText("改\n")
        val impact = history.undoImpact(second, emptySet())
        assertEquals(listOf(CommitFile("a.txt", 'M')), impact.files); assertTrue(impact.allowed)
        assertEquals("2\n", File(root, "a.txt").readText())
        history.undo(second, impact.token, emptySet())
        assertEquals("1\n", File(root, "a.txt").readText()); assertEquals("改\n", File(root, "b.txt").readText())
        assertEquals(4, history.log(10).commits.size)
        assertEquals(listOf("b.txt"), review.groups().unstaged)
        assertThrows(IllegalStateException::class.java) { history.undo(second, impact.token, emptySet()) }
    }

    @Test fun 反向首个提交与冲突() {
        val first = commit("一", "a.txt" to "1\n")
        val only = history.undoImpact(first, emptySet())
        assertEquals(listOf(CommitFile("a.txt", 'D')), only.files)
        val second = commit("二", "a.txt" to "2\n")
        commit("三", "a.txt" to "3\n")
        val impact = history.undoImpact(second, emptySet())
        assertFalse(impact.allowed); assertEquals('U', impact.files.single().code)
        assertEquals("3\n", File(root, "a.txt").readText())
    }

    @Test fun 还原文件前复核() {
        val first = commit("一", "a.txt" to "1\n", "b.txt" to "b\n")
        commit("二", "a.txt" to "2\n", "b.txt" to null, "c.txt" to "c\n")
        val names = setOf("a.txt", "b.txt", "c.txt")
        val impact = history.restoreImpact(first, names, emptySet())
        assertEquals("MAD", impact.files.joinToString("") { it.code.toString() })
        File(root, "a.txt").writeText("变\n")
        assertThrows(IllegalStateException::class.java) { history.restore(first, names, impact.token, emptySet()) }
        assertEquals("变\n", File(root, "a.txt").readText())
        File(root, "a.txt").writeText("2\n")
        history.restore(first, names, history.restoreImpact(first, names, emptySet()).token, emptySet())
        assertEquals("1\n", File(root, "a.txt").readText()); assertEquals("b\n", File(root, "b.txt").readText()); assertFalse(File(root, "c.txt").exists())
        assertTrue(root.list()!!.none { it.startsWith(".mio-restore") })
        assertEquals("二", history.log(1).commits.single().subject)
    }

    @Test fun 二进制文件显示原因且可整体暂存() {
        commit("一", "a.txt" to "1\n")
        File(root, "x.bin").writeBytes(byteArrayOf(0, 1, 2, 0))
        assertEquals(listOf("x.bin"), review.groups().untracked)
        val view = review.view(ReviewPath("x.bin", false))
        assertNull(view.patch); assertNotNull(view.reason); assertEquals(4L, view.after)
        review.moveFile(ReviewPath("x.bin", false)); assertEquals(listOf("x.bin"), review.groups().staged)
        review.moveFile(ReviewPath("x.bin", true)); assertEquals(listOf("x.bin"), review.groups().untracked)
        File(root, "a.txt").delete()
        review.moveFile(ReviewPath("a.txt", false)); assertEquals(listOf("a.txt"), review.groups().staged)
    }

    @Test fun 冲突未解决时不能提交() {
        commit("一", "a.txt" to "1\n")
        history.createBranch("dev", null)
        commit("二", "a.txt" to "2\n")
        git.checkout().setName("dev").call()
        commit("三", "a.txt" to "3\n")
        git.merge().include(git.repository.resolve("main")).call()
        assertEquals(listOf("a.txt"), review.groups().conflicts)
        assertThrows(IllegalStateException::class.java) { GitWorkspaceService(root).commitAll("x") }
        assertThrows(IllegalStateException::class.java) { review.resolve("a.txt") }
        assertNotNull(history.switchImpact("main", emptySet()).reason)
        File(root, "a.txt").writeText("合并\n"); review.resolve("a.txt")
        GitWorkspaceService(root).commitAll("合并", stagedOnly = true)
        assertEquals(2, history.log(1).commits.single().parents.size)
    }
}
