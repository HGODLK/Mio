package com.mio.data.storage

import java.util.Locale

/** 设备存储权限级别；纯 Kotlin 模型，便于不依赖 Android 的单元测试。 */
enum class DeviceAccessLevel { NONE, READ_ONLY, FULL }

/** 获取设备存储访问权的方式：Android 11+ 跳系统“所有文件访问权限”，Android 10 及以下请求运行时权限。 */
enum class DeviceGrantRoute { NONE, ALL_FILES_ACCESS_SETTINGS, RUNTIME_PERMISSIONS }

/** 权限判定纯逻辑：只根据系统版本与授权快照给出状态，不直接访问 Android API。 */
object DevicePermissionPolicy {
    const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
    const val WRITE_EXTERNAL_STORAGE = "android.permission.WRITE_EXTERNAL_STORAGE"
    private const val ALL_FILES_ACCESS_API = 30
    private const val LEGACY_STORAGE_API = 29

    fun usesAllFilesAccess(apiLevel: Int): Boolean = apiLevel >= ALL_FILES_ACCESS_API

    fun runtimePermissions(apiLevel: Int): List<String> =
        if (usesAllFilesAccess(apiLevel)) emptyList() else listOf(READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE)

    fun evaluate(
        apiLevel: Int,
        isExternalStorageManager: Boolean,
        isLegacyStorage: Boolean,
        grantedPermissions: Set<String>,
    ): DeviceAccessLevel {
        if (usesAllFilesAccess(apiLevel)) {
            return if (isExternalStorageManager) DeviceAccessLevel.FULL else DeviceAccessLevel.NONE
        }
        // Android 10 只有处于旧版存储模式时，文件路径访问才可靠；定向存储开启时退回 SAF 方案。
        if (apiLevel >= LEGACY_STORAGE_API && !isLegacyStorage) return DeviceAccessLevel.NONE
        val read = READ_EXTERNAL_STORAGE in grantedPermissions
        val write = WRITE_EXTERNAL_STORAGE in grantedPermissions
        return when {
            read && write -> DeviceAccessLevel.FULL
            read -> DeviceAccessLevel.READ_ONLY
            else -> DeviceAccessLevel.NONE
        }
    }

    fun grantRoute(apiLevel: Int, level: DeviceAccessLevel): DeviceGrantRoute = when {
        level != DeviceAccessLevel.NONE -> DeviceGrantRoute.NONE
        usesAllFilesAccess(apiLevel) -> DeviceGrantRoute.ALL_FILES_ACCESS_SETTINGS
        else -> DeviceGrantRoute.RUNTIME_PERMISSIONS
    }
}

/** 设备存储访问状态快照，供界面展示授权说明与选择授权方式。 */
data class DeviceAccessState(
    val level: DeviceAccessLevel = DeviceAccessLevel.NONE,
    val sdkLevel: Int = 0,
    val runtimePermissions: List<String> = emptyList(),
    val route: DeviceGrantRoute = DeviceGrantRoute.NONE,
    /** Android 10 未处于旧版存储模式时为 true，此时文件路径访问不可靠。 */
    val restrictedByScopedStorage: Boolean = false,
) {
    val granted: Boolean get() = level != DeviceAccessLevel.NONE
    val canWrite: Boolean get() = level == DeviceAccessLevel.FULL
}

/** 设备目录面包屑节点。 */
data class DeviceCrumb(val label: String, val path: String)

/** 设备目录中的单条子项（文件或文件夹）。 */
data class DeviceEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean = false,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
) {
    val isHidden: Boolean get() = name.startsWith(".")
}

/** 单层目录的读取结果。 */
data class DeviceListing(
    val path: String,
    val volumeRoot: String,
    val rootLabel: String,
    val breadcrumbs: List<DeviceCrumb>,
    val parent: String?,
    val entries: List<DeviceEntry>,
    val canWrite: Boolean,
)

/** 设备文件入口类型。 */
enum class DeviceRootKind { INTERNAL, DOWNLOADS, DOCUMENTS, PICTURES, MOVIES, SD_CARD, MUMU }

/** 设备存储入口（内部存储、下载、文档、图片、视频、SD 卡）。 */
data class DeviceLocation(
    val kind: DeviceRootKind,
    val label: String,
    val path: String,
    val volumeRoot: String,
) {
    val rootLabel: String get() = when (kind) {
        DeviceRootKind.SD_CARD -> "SD 卡"
        DeviceRootKind.MUMU -> "MuMu 共享文件"
        else -> "内部存储"
    }
}

/** 候选入口；仓库探测存在性后交给 [DeviceLocations.resolve] 统一过滤去重。 */
data class DeviceLocationCandidate(
    val kind: DeviceRootKind,
    val label: String,
    val path: String,
    val volumeRoot: String,
    val available: Boolean = true,
)

/** 入口去重与过滤：只保留存在且位于对应卷根内的路径，保持入口顺序。 */
object DeviceLocations {
    fun resolve(candidates: List<DeviceLocationCandidate>): List<DeviceLocation> =
        candidates.asSequence()
            .filter { it.available }
            .filter { it.path.isNotBlank() && it.volumeRoot.isNotBlank() }
            .map { candidate ->
                DeviceLocation(
                    kind = candidate.kind,
                    label = candidate.label,
                    path = DevicePathPolicy.normalize(candidate.path),
                    volumeRoot = DevicePathPolicy.normalize(candidate.volumeRoot),
                )
            }
            .filter { !DevicePathPolicy.isRestricted(it.path) && DevicePathPolicy.isWithin(it.volumeRoot, it.path) }
            .distinctBy { it.path }
            .toList()
}

/** 目录列表纯逻辑：隐藏文件过滤、Android/data 与 Android/obb 边界过滤、目录优先排序与去重。 */
object DeviceDirectoryPolicy {
    fun prepare(entries: List<DeviceEntry>, showHidden: Boolean): List<DeviceEntry> =
        entries.asSequence()
            .filter { it.name.isNotBlank() && it.path.isNotBlank() }
            .filter { showHidden || !it.isHidden }
            .filter { !DevicePathPolicy.isRestricted(it.path) }
            .distinctBy { DevicePathPolicy.normalize(it.path) }
            .sortedWith(
                compareBy<DeviceEntry> { !it.isDirectory }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
                    .thenBy { it.name },
            )
            .toList()
}

/**
 * 设备路径纯逻辑：统一分隔符、面包屑、上一级边界、目录名校验和受限目录判定。
 * 所有边界判断都按路径段比较，避免 `/storage/emulated/0` 误匹配 `/storage/emulated/01`。
 */
object DevicePathPolicy {
    const val MUMU_ROOT = "/mnt/shared/MuMuShared"

    fun isMuMuPath(path: String): Boolean =
        (path == MUMU_ROOT || path.startsWith("$MUMU_ROOT/")) &&
            path.split('/').none { it == "." || it == ".." }

    fun isDirectPath(path: String): Boolean =
        (path.startsWith("/storage/") || isMuMuPath(path)) && !isRestricted(path) &&
            path.split('/').none { it == "." || it == ".." }


    // 只匹配卷根下的 Android/data 与 Android/obb（主存储 /storage/emulated/<用户>、SD 卡 /storage/<卷ID> 及其 /mnt/media_rw 实体路径）。
    private val RESTRICTED = Regex(
        "^(?:/storage/(?:emulated/[^/]+|self/primary|[^/]+)|/mnt/media_rw/[^/]+|$MUMU_ROOT)/Android/(data|obb)(/|$)",
        RegexOption.IGNORE_CASE,
    )
    private val CRUMB_ALIASES = mapOf(
        "download" to "下载",
        "downloads" to "下载",
        "documents" to "文档",
        "pictures" to "图片",
        "movies" to "视频",
        "dcim" to "相机",
        "music" to "音乐",
    )

    fun normalize(path: String): String {
        val raw = path.replace('\\', '/')
        if (raw.isEmpty()) return ""
        val collapsed = StringBuilder(raw.length)
        var lastSlash = false
        for (ch in raw) {
            if (ch == '/') {
                if (!lastSlash) collapsed.append(ch)
                lastSlash = true
            } else {
                collapsed.append(ch)
                lastSlash = false
            }
        }
        var result = collapsed.toString()
        if (result.length > 1) result = result.trimEnd('/')
        return result.ifEmpty { "/" }
    }

    fun isWithin(root: String, path: String): Boolean {
        val normalizedRoot = normalize(root)
        val normalizedPath = normalize(path)
        if (normalizedRoot.isEmpty() || normalizedPath.isEmpty()) return false
        if (normalizedPath == normalizedRoot) return true
        val prefix = if (normalizedRoot == "/") "/" else "$normalizedRoot/"
        return normalizedPath.startsWith(prefix)
    }

    /** 设备共享存储路径的粗略前缀校验；更严格的卷根边界由目录仓库按实际探测到的根判断。 */
    fun isAllowedStoragePath(path: String): Boolean {
        val normalized = normalize(path)
        return isMuMuPath(normalized) || normalized.startsWith("/storage/") || normalized.startsWith("/mnt/media_rw/")
    }

    fun childPath(parent: String, name: String): String {
        val normalizedParent = normalize(parent)
        val child = name.trim()
        return when {
            normalizedParent.isEmpty() -> child
            normalizedParent == "/" -> "/$child"
            else -> "$normalizedParent/$child"
        }
    }

    /** 返回上一级；已到卷根或路径不在卷根内时返回 null，保证不会浏览到设备存储根之外。 */
    fun parentOf(path: String, root: String): String? {
        val normalizedPath = normalize(path)
        val normalizedRoot = normalize(root)
        if (normalizedRoot.isEmpty() || !isWithin(normalizedRoot, normalizedPath)) return null
        if (normalizedPath == normalizedRoot) return null
        val parent = normalizedPath.substringBeforeLast('/', "").ifEmpty { "/" }
        return parent.takeIf { isWithin(normalizedRoot, it) && it != normalizedPath }
    }

    fun labelForSegment(segment: String): String = CRUMB_ALIASES[segment.lowercase(Locale.ROOT)] ?: segment

    /** 生成从卷根到当前目录的面包屑，当前目录在卷根内时至少包含卷根一项。 */
    fun breadcrumbs(rootLabel: String, root: String, current: String): List<DeviceCrumb> {
        val normalizedRoot = normalize(root)
        val normalizedCurrent = normalize(current)
        val rootCrumb = DeviceCrumb(rootLabel, normalizedRoot)
        if (normalizedRoot.isEmpty() || !isWithin(normalizedRoot, normalizedCurrent) || normalizedCurrent == normalizedRoot) {
            return listOf(rootCrumb)
        }
        val result = ArrayList<DeviceCrumb>()
        result += rootCrumb
        var built = normalizedRoot
        normalizedCurrent.removePrefix(normalizedRoot).trimStart('/').split('/')
            .filter { it.isNotBlank() }
            .forEach { segment ->
                built = childPath(built, segment)
                result += DeviceCrumb(labelForSegment(segment), built)
            }
        return result
    }

    /** 平台边界：不访问卷根下的 Android/data 与 Android/obb（含其子目录），Android/media 等仍可正常浏览。 */
    fun isRestricted(path: String): Boolean = RESTRICTED.containsMatchIn(normalize(path))

    /** 校验新建文件夹名称，返回错误文案；合法返回 null。 */
    fun validateFolderName(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> "请输入文件夹名称"
            trimmed == "." || trimmed == ".." -> "文件夹名称无效"
            trimmed.length > 255 -> "文件夹名称过长"
            '/' in trimmed || '\\' in trimmed -> "文件夹名称不能包含斜杠"
            trimmed.any { it.code < 0x20 } -> "文件夹名称不能包含控制字符"
            else -> null
        }
    }

    /** 用目录名作为工作区默认显示名称；内部存储卷根与 SD 卡卷根使用可读名称。 */
    fun displayName(path: String): String {
        val normalized = normalize(path)
        return when {
            normalized == MUMU_ROOT -> "MuMu 共享文件"
            normalized == "/storage/emulated/0" || normalized == "/storage/self/primary" -> "内部存储"
            Regex("^/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$").matches(normalized) -> "SD 卡"
            normalized == "/storage" || normalized == "/" -> "设备文件夹"
            else -> normalized.substringAfterLast('/').ifBlank { "设备文件夹" }
        }
    }
}
