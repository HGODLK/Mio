package com.deskone.tools

import java.io.ByteArrayOutputStream
import java.io.File
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.FileTreeIterator

/** 只读工作树，不改暂存区。保留标准补丁的路径、行号与换行信息。 */
internal fun workspacePatch(root: File): String {
    val gitDir = File(root, ".git")
    if (!gitDir.isDirectory) return ""
    val bytes = object : ByteArrayOutputStream() {
        override fun write(b: ByteArray, off: Int, len: Int) {
            require(size() + len <= 4_000_000)
            super.write(b, off, len)
        }
    }
    FileRepositoryBuilder().setGitDir(gitDir).setWorkTree(root).setMustExist(true).build().use { repo ->
        repo.newObjectReader().use { reader ->
            val base = repo.resolve("HEAD^{tree}")?.let { tree ->
                CanonicalTreeParser().apply { reset(reader, tree) }
            } ?: EmptyTreeIterator()
            DiffFormatter(bytes).use { formatter ->
                formatter.setRepository(repo)
                formatter.setBinaryFileThreshold(1_000_000)
                formatter.scan(base, FileTreeIterator(repo)).forEach { diff ->
                    if (listOf(diff.oldPath, diff.newPath).none { path ->
                        path.substringAfterLast('/').lowercase().let {
                            it.startsWith(".env") || it in setOf("local.properties", "credentials.json", "id_rsa", "id_ed25519") ||
                                it.substringAfterLast('.') in setOf("pem", "key", "jks", "p12", "keystore")
                        }
                    }) formatter.format(diff)
                }
            }
        }
    }
    return bytes.toString("UTF-8")
}
