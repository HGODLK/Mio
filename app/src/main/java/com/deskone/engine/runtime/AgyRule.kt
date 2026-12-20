package com.deskone.engine.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/** 独立规则文件，避免覆盖用户的 GEMINI.md 或其他规则。 */
internal fun syncAgyRule(rootfs: File, prompt: String) {
    val folder = File(rootfs.canonicalFile, "root/.gemini/config/rules")
    val file = File(folder, "deskone-system.md")
    val header = "---\ntrigger: always_on\ndescription: DeskOne 全局提示词\n---\n"
    if (folder.canonicalFile != folder || Files.isSymbolicLink(file.toPath())) return
    if (Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
        if (!file.isFile || !file.bufferedReader().use { it.readLine() == "---" &&
                it.readLine() == "trigger: always_on" && it.readLine() == "description: DeskOne 全局提示词" }) return
    }
    if (prompt.isBlank()) {
        Files.deleteIfExists(file.toPath())
        return
    }
    folder.mkdirs()
    val temp = File.createTempFile("deskone", ".tmp", folder)
    try {
        temp.writeText(header + prompt.trim() + "\n")
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        temp.delete()
    }
}
