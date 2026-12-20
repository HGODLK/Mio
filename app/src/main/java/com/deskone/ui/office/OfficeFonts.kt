package com.deskone.ui.office

import android.content.Context
import com.deskone.R
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 与 Collabora 的用户字体目录共用文件，原文档字体仍优先匹配。 */
internal fun prepareOfficeFonts(context: Context) {
    val folder = File(context.dataDir, "user/fonts")
    val fonts = mapOf("Regular" to R.font.sarasa_ui_sc_regular, "Bold" to R.font.sarasa_ui_sc_bold)
    for ((weight, resource) in fonts) {
        val target = File(folder, "SarasaUiSC-$weight.ttf")
        if (target.isFile) continue
        try {
            folder.mkdirs()
            val temp = File.createTempFile("sarasa-", ".tmp", folder)
            try {
                context.resources.openRawResource(resource).use { input -> temp.outputStream().use { input.copyTo(it) } }
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally { temp.delete() }
        } catch (_: java.io.IOException) {
            // 磁盘空间不足时仍然使用引擎自带的字体。
            return
        }
    }
}
