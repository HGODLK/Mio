package com.deskone.data.workspace

import com.deskone.data.storage.DevicePathPolicy

/**
 * 设备目录工作区的源路径编码。
 * 复用 Project.sourceTreeUri 存储 `device:///storage/...`，与 SAF 的 `content://` 树 URI 区分并随工作区记录持久化；
 * 运行时仍使用 rootfs 内的真实工作副本，Agent 不会直接拿到设备原目录。
 */
object DeviceWorkspaceSource {
    const val PREFIX = "device://"

    fun encode(path: String): String = PREFIX + DevicePathPolicy.normalize(path)

    fun decode(source: String?): String? {
        val raw = source ?: return null
        if (!raw.startsWith(PREFIX)) return null
        val path = raw.removePrefix(PREFIX)
        return path.takeIf { it.startsWith("/") && it.length > 1 }
    }

    fun isDeviceSource(source: String?): Boolean = decode(source) != null
}