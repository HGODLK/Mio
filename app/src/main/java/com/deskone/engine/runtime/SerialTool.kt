package com.deskone.engine.runtime

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val SERIAL_TOOL = "/opt/deskone/desk-usb.py"

internal fun serialTool(context: Context): File {
    val script = File(context.cacheDir, "desk-usb.py")
    val temp = File.createTempFile("serial-", ".tmp", context.cacheDir)
    try {
        context.assets.open(script.name).use { input -> temp.outputStream().use { input.copyTo(it) } }
        Files.move(temp.toPath(), script.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { temp.delete() }
    return script
}
