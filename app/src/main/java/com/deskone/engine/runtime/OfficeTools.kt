package com.deskone.engine.runtime

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 只装配已校验的随包资产。技能压缩包由 Agent 按实际任务解开。 */
internal fun officeTools(context: Context): File {
    val target = File(context.noBackupFilesDir, "office-tools-165")
    if (File(target, "ready").isFile) return target
    target.mkdirs()
    for (name in listOf("officecli", "officecli.tgz", "docx.tgz", "ppt-master.tgz")) {
        val temp = File.createTempFile("office-", ".part", target)
        try {
            context.assets.open("deskone-office/$name").use { input ->
                temp.outputStream().use { input.copyTo(it) }
            }
            if (name == "officecli") check(temp.setExecutable(true, true))
            Files.move(temp.toPath(), File(target, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    File(target, "ready").createNewFile()
    return target
}
