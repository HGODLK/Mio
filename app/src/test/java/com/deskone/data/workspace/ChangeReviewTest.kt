package com.deskone.data.workspace

import org.eclipse.jgit.api.Git
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChangeReviewTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun partialStageAndUnstageNeverRewriteWorkingCopy() {
        val root = temp.newFolder()
        val file = root.resolve("example.txt")
        val original = "A\r\nkeep\r\nB"
        val changed = "a\r\nkeep\r\nb\r\n"
        Git.init().setDirectory(root).call().use { git ->
            git.repository.config.apply { setString("core", null, "autocrlf", "false"); save() }
            file.writeText(original)
            git.add().addFilepattern(".").call()
            git.commit().setMessage("开始").setAuthor("test", "test@local").setCommitter("test", "test@local").call()
        }
        val review = ChangeReview(root)
        file.writeText(changed)
        val patch = review.load(review.paths().single())
        assertEquals(2, patch.blocks.size)
        review.updateIndex(patch, patch.blocks.first())
        val staged = review.load(review.paths().first { it.staged })
        assertEquals("a\r\nkeep\r\nB", staged.after!!.text)
        assertThrows(IllegalStateException::class.java) { review.updateIndex(patch) }
        review.updateIndex(staged)
        assertFalse(review.paths().single().staged)
        assertEquals(changed, file.readText())
        file.writeText("updated")
        assertThrows(IllegalStateException::class.java) { review.updateIndex(patch) }
    }

    @Test fun newFileCanLeaveTheIndexWithoutDeletion() {
        val root = temp.newFolder()
        Git.init().setDirectory(root).call().close()
        val file = root.resolve("new.txt").apply { writeText("new") }
        val review = ChangeReview(root)
        review.updateIndex(review.load(review.paths().single()))
        assertTrue(review.paths().single().staged)
        review.updateIndex(review.load(review.paths().single()))
        assertFalse(review.paths().single().staged)
        assertEquals("new", file.readText())
    }
}
