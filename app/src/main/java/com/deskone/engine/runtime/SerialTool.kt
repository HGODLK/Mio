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

internal const val DEVICE_TOOLS = "/opt/deskone/devices"
internal val deviceSocket = "deskone-" + java.util.UUID.randomUUID()

@Synchronized
internal fun deviceTools(context: Context): File {
    val root = File(context.noBackupFilesDir, "device-tools")
    val version = File(root,".stamp")
    val stamp = File(context.applicationInfo.sourceDir).lastModified().toString()
    if (version.isFile && version.readText() == stamp) return root
    java.util.zip.ZipInputStream(context.assets.open("devices.zip").buffered()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val target = File(root,entry.name)
            require(target.canonicalPath.startsWith(root.canonicalPath + "/"))
            target.parentFile!!.mkdirs()
            val temp = File.createTempFile("tool-", ".tmp", target.parentFile)
            try {
                temp.outputStream().use { zip.copyTo(it) }
                if (entry.name.startsWith("bin/")) check(temp.setExecutable(true,true))
                Files.move(temp.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)
            } finally { temp.delete() }
        }
    }
    version.writeText(stamp)
    return root
}
