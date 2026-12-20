package com.deskone.engine.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

/** 保留用户钩子。只在全局配置中注册追加父子索引的命令，不复制会话正文。 */
internal fun registerAgyHistory(rootfs: File) {
    val folder = File(rootfs.canonicalFile, "root/.gemini/config")
    val file = File(folder, "hooks.json")
    if (folder.canonicalFile != folder || Files.isSymbolicLink(file.toPath())) return
    val config = if (file.exists()) JSONObject(file.readText()) else JSONObject()
    if (config.has("deskone-children")) return
    val command = JSONObject().put("type", "command").put("timeout", 5)
        .put("command", "node /opt/deskone/agent-host/lib/agents/agy-history.mjs")
    val events = JSONArray().put(JSONObject().put("hooks", JSONArray().put(command)))
    config.put("deskone-children", JSONObject().put("SessionStart", events).put("Stop", events))
    folder.mkdirs()
    val temp = File.createTempFile("deskone-hooks", ".tmp", folder)
    try {
        temp.writeText(config.toString(2))
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally { temp.delete() }
}
