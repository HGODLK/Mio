package com.deskone.state

import android.content.Context
import android.util.Base64
import com.deskone.dsh.AgentInputImage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 只存压缩后的附件，历史 JSON 记录随机标识，避免每次增量都序列化整张图片。 */
internal class SentImages(context: Context) {
    private val folder = File(context.filesDir, "state/chat-images")
    private val pending = java.util.concurrent.ConcurrentHashMap<String, AgentInputImage>()
    fun stage(images: List<AgentInputImage>) = images.map {
        val id = "local-" + UUID.randomUUID()
        pending[id] = it
        id
    }

    suspend fun persist(ids: List<String>) = withContext(Dispatchers.IO) {
        if (ids.isNotEmpty()) folder.mkdirs()
        for (id in ids) {
            val image = pending[id] ?: continue
            try {
                val temp = File(folder, "$id.tmp")
                temp.writeBytes(Base64.decode(image.base64, Base64.DEFAULT))
                check(temp.renameTo(File(folder,id)))
            } finally { pending.remove(id) }
        }
    }

    suspend fun read(id: String): ByteArray? = withContext(Dispatchers.IO) {
        if (!id.matches(Regex("local-[a-f0-9-]{36}"))) return@withContext null
        pending[id]?.let { Base64.decode(it.base64, Base64.DEFAULT) }
            ?: runCatching { File(folder,id).readBytes() }.getOrNull()
    }
}
