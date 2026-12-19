package com.deskone.data.storage

import com.deskone.data.workspace.DeviceWorkspaceSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设备存储纯逻辑单测：路径面包屑、隐藏文件过滤、目录排序、入口去重与权限状态判定。 */
class DeviceStoragePolicyTest {
    private val root = "/storage/emulated/0"
    private val read = DevicePermissionPolicy.READ_EXTERNAL_STORAGE
    private val write = DevicePermissionPolicy.WRITE_EXTERNAL_STORAGE

    @Test
    fun normalizeCollapsesSlashesAndTrailingSlash() {
        assertEquals("$root/Documents", DevicePathPolicy.normalize("/storage//emulated/0/Documents/"))
        assertEquals("$root/Documents", DevicePathPolicy.normalize("\\storage\\emulated\\0\\Documents\\"))
        assertEquals("/", DevicePathPolicy.normalize("/"))
        assertEquals("", DevicePathPolicy.normalize(""))
    }

    @Test
    fun breadcrumbsFollowVolumeRootAndChineseAliases() {
        assertEquals(
            listOf(
                DeviceCrumb("内部存储", root),
                DeviceCrumb("文档", "$root/Documents"),
                DeviceCrumb("项目A", "$root/Documents/项目A"),
            ),
            DevicePathPolicy.breadcrumbs("内部存储", root, "$root/Documents/项目A/"),
        )
        assertEquals(listOf(DeviceCrumb("内部存储", root)), DevicePathPolicy.breadcrumbs("内部存储", root, root))
        // 下载入口属于内部存储卷，面包屑从卷根开始而不是把“下载”当根。
        assertEquals(
            listOf(DeviceCrumb("内部存储", root), DeviceCrumb("下载", "$root/Download")),
            DevicePathPolicy.breadcrumbs("内部存储", root, "$root/Download"),
        )
        assertEquals(
            listOf(DeviceCrumb("SD 卡", "/storage/1234-ABCD"), DeviceCrumb("笔记", "/storage/1234-ABCD/笔记")),
            DevicePathPolicy.breadcrumbs("SD 卡", "/storage/1234-ABCD", "/storage/1234-ABCD/笔记"),
        )
    }

    @Test
    fun parentStopsAtVolumeRoot() {
        assertEquals(root, DevicePathPolicy.parentOf("$root/Documents", root))
        assertEquals("$root/Documents", DevicePathPolicy.parentOf("$root/Documents/子目录", root))
        assertNull(DevicePathPolicy.parentOf(root, root))
        assertNull(DevicePathPolicy.parentOf("/storage/other/foo", root))
        // 相同前缀的另一个卷不能被误判为在根内。
        assertNull(DevicePathPolicy.parentOf("/storage/emulated/01", root))
        assertFalse(DevicePathPolicy.isWithin(root, "/storage/emulated/01/x"))
        assertTrue(DevicePathPolicy.isWithin(root, root))
        assertTrue(DevicePathPolicy.isWithin(root, "$root/Documents"))
    }

    @Test
    fun restrictedDirectoriesAreHiddenButMediaAllowed() {
        assertTrue(DevicePathPolicy.isRestricted("$root/Android/data/com.example"))
        assertTrue(DevicePathPolicy.isRestricted("$root/Android/obb"))
        assertTrue(DevicePathPolicy.isRestricted("$root/Android/data/"))
        assertTrue(DevicePathPolicy.isRestricted("/storage/1234-ABCD/Android/data"))
        assertTrue(DevicePathPolicy.isRestricted("/storage/1234-ABCD/Android/obb/x"))
        assertTrue(DevicePathPolicy.isRestricted("/mnt/media_rw/1234-ABCD/Android/data"))
        assertFalse(DevicePathPolicy.isRestricted("$root/Android/media/com.example"))
        assertFalse(DevicePathPolicy.isRestricted("$root/Android"))
        assertFalse(DevicePathPolicy.isRestricted("$root/Documents/Android/data"))
        assertFalse(DevicePathPolicy.isRestricted("$root/Documents"))
        assertTrue(DevicePathPolicy.isAllowedStoragePath(root))
        assertTrue(DevicePathPolicy.isAllowedStoragePath("/storage/1234-ABCD/Documents"))
        assertFalse(DevicePathPolicy.isAllowedStoragePath("/data/local/tmp"))
        assertFalse(DevicePathPolicy.isAllowedStoragePath("relative/path"))
    }

    @Test
    fun folderNameValidationRejectsUnsafeNames() {
        assertNull(DevicePathPolicy.validateFolderName("项目 2026"))
        assertEquals("请输入文件夹名称", DevicePathPolicy.validateFolderName("   "))
        assertEquals("文件夹名称无效", DevicePathPolicy.validateFolderName("."))
        assertEquals("文件夹名称无效", DevicePathPolicy.validateFolderName(".."))
        assertEquals("文件夹名称不能包含斜杠", DevicePathPolicy.validateFolderName("a/b"))
        assertEquals("文件夹名称不能包含斜杠", DevicePathPolicy.validateFolderName("a\\b"))
        assertEquals("文件夹名称不能包含控制字符", DevicePathPolicy.validateFolderName("a\nb"))
        assertEquals("文件夹名称过长", DevicePathPolicy.validateFolderName("a".repeat(256)))
        assertEquals("项目A", DevicePathPolicy.displayName("$root/Documents/项目A/"))
        assertEquals("内部存储", DevicePathPolicy.displayName(root))
        assertEquals("SD 卡", DevicePathPolicy.displayName("/storage/1234-ABCD"))
        assertEquals("设备文件夹", DevicePathPolicy.displayName("/storage"))
    }

    @Test
    fun hiddenEntriesFilteredByDefaultAndShownWhenEnabled() {
        val entries = listOf(
            DeviceEntry("$root/.git", ".git", isDirectory = true),
            DeviceEntry("$root/.hidden.md", ".hidden.md"),
            DeviceEntry("$root/notes.md", "notes.md"),
            DeviceEntry("$root/docs", "docs", isDirectory = true),
        )
        assertEquals(listOf("docs", "notes.md"), DeviceDirectoryPolicy.prepare(entries, showHidden = false).map { it.name })
        assertEquals(
            listOf(".git", "docs", ".hidden.md", "notes.md"),
            DeviceDirectoryPolicy.prepare(entries, showHidden = true).map { it.name },
        )
    }

    @Test
    fun directoriesSortBeforeFilesCaseInsensitive() {
        val entries = listOf(
            DeviceEntry("$root/b.txt", "b.txt"),
            DeviceEntry("$root/Zeta", "Zeta", isDirectory = true),
            DeviceEntry("$root/A.md", "A.md"),
            DeviceEntry("$root/alpha", "alpha", isDirectory = true),
            DeviceEntry("$root/a.md", "a.md"),
        )
        val sorted = DeviceDirectoryPolicy.prepare(entries, showHidden = false)
        assertEquals(listOf("alpha", "Zeta", "A.md", "a.md", "b.txt"), sorted.map { it.name })
        assertTrue(sorted.take(2).all { it.isDirectory })
    }

    @Test
    fun directoryPreparationFiltersRestrictedAndDuplicateEntries() {
        val entries = listOf(
            DeviceEntry("$root/Android", "Android", isDirectory = true),
            DeviceEntry("$root/Android/data", "data", isDirectory = true),
            DeviceEntry("$root/Android/obb", "obb", isDirectory = true),
            DeviceEntry("$root/Android/media", "media", isDirectory = true),
            DeviceEntry("$root/docs", "docs", isDirectory = true),
            DeviceEntry("$root/docs", "docs", isDirectory = true),
        )
        val prepared = DeviceDirectoryPolicy.prepare(entries, showHidden = false)
        assertEquals(listOf("Android", "docs", "media"), prepared.map { it.name })
    }

    @Test
    fun locationsFilterMissingAndDeduplicateKeepingOrder() {
        val candidates = listOf(
            DeviceLocationCandidate(DeviceRootKind.INTERNAL, "内部存储", root, root, available = true),
            DeviceLocationCandidate(DeviceRootKind.DOWNLOADS, "下载", "$root/Download/", root, available = true),
            DeviceLocationCandidate(DeviceRootKind.DOCUMENTS, "文档", "$root/Documents", root, available = false),
            DeviceLocationCandidate(DeviceRootKind.PICTURES, "图片", "$root/Pictures", root, available = true),
            DeviceLocationCandidate(DeviceRootKind.MOVIES, "视频", "$root/Movies", root, available = true),
            DeviceLocationCandidate(DeviceRootKind.DOWNLOADS, "下载重复", "$root/Download", root, available = true),
            DeviceLocationCandidate(DeviceRootKind.SD_CARD, "SD 卡", "/storage/1234-ABCD", "/storage/1234-ABCD", available = true),
            DeviceLocationCandidate(DeviceRootKind.SD_CARD, "越界入口", "/elsewhere/dir", "/storage/1234-ABCD", available = true),
            DeviceLocationCandidate(DeviceRootKind.SD_CARD, "受限入口", "/storage/1234-ABCD/Android/data", "/storage/1234-ABCD", available = true),
        )
        val resolved = DeviceLocations.resolve(candidates)
        assertEquals(
            listOf(DeviceRootKind.INTERNAL, DeviceRootKind.DOWNLOADS, DeviceRootKind.PICTURES, DeviceRootKind.MOVIES, DeviceRootKind.SD_CARD),
            resolved.map { it.kind },
        )
        assertEquals("$root/Download", resolved[1].path)
        assertEquals("下载", resolved[1].label)
        assertEquals("内部存储", resolved[0].rootLabel)
        assertEquals("内部存储", resolved[1].rootLabel)
        assertEquals("SD 卡", resolved.last().rootLabel)
    }

    @Test
    fun android11AndAboveRequireAllFilesAccess() {
        assertEquals(DeviceAccessLevel.NONE, DevicePermissionPolicy.evaluate(30, isExternalStorageManager = false, isLegacyStorage = false, grantedPermissions = setOf(read, write)))
        assertEquals(DeviceAccessLevel.FULL, DevicePermissionPolicy.evaluate(33, isExternalStorageManager = true, isLegacyStorage = false, grantedPermissions = emptySet()))
        assertEquals(DeviceAccessLevel.NONE, DevicePermissionPolicy.evaluate(31, isExternalStorageManager = false, isLegacyStorage = true, grantedPermissions = emptySet()))
        assertTrue(DevicePermissionPolicy.usesAllFilesAccess(30))
        assertFalse(DevicePermissionPolicy.usesAllFilesAccess(29))
        assertTrue(DevicePermissionPolicy.runtimePermissions(30).isEmpty())
        assertEquals(DeviceGrantRoute.ALL_FILES_ACCESS_SETTINGS, DevicePermissionPolicy.grantRoute(34, DeviceAccessLevel.NONE))
        assertEquals(DeviceGrantRoute.NONE, DevicePermissionPolicy.grantRoute(34, DeviceAccessLevel.FULL))
    }

    @Test
    fun android11PermissionStateUsesSettingsRoute() {
        val sdk = 34
        val none = DeviceAccessState(
            level = DevicePermissionPolicy.evaluate(sdk, isExternalStorageManager = false, isLegacyStorage = false, grantedPermissions = emptySet()),
            sdkLevel = sdk,
            runtimePermissions = DevicePermissionPolicy.runtimePermissions(sdk),
            route = DevicePermissionPolicy.grantRoute(sdk, DeviceAccessLevel.NONE),
        )
        assertFalse(none.granted)
        assertFalse(none.canWrite)
        assertTrue(none.runtimePermissions.isEmpty())
        assertEquals(DeviceGrantRoute.ALL_FILES_ACCESS_SETTINGS, none.route)

        val granted = none.copy(
            level = DevicePermissionPolicy.evaluate(sdk, isExternalStorageManager = true, isLegacyStorage = false, grantedPermissions = emptySet()),
            route = DeviceGrantRoute.NONE,
        )
        assertTrue(granted.granted)
        assertTrue(granted.canWrite)
    }

    @Test
    fun android10RequiresLegacyStorageAndRuntimePermissions() {
        assertEquals(DeviceAccessLevel.NONE, DevicePermissionPolicy.evaluate(29, isExternalStorageManager = false, isLegacyStorage = false, grantedPermissions = setOf(read, write)))
        assertEquals(DeviceAccessLevel.NONE, DevicePermissionPolicy.evaluate(29, isExternalStorageManager = false, isLegacyStorage = true, grantedPermissions = emptySet()))
        assertEquals(DeviceAccessLevel.READ_ONLY, DevicePermissionPolicy.evaluate(29, isExternalStorageManager = false, isLegacyStorage = true, grantedPermissions = setOf(read)))
        assertEquals(DeviceAccessLevel.FULL, DevicePermissionPolicy.evaluate(29, isExternalStorageManager = false, isLegacyStorage = true, grantedPermissions = setOf(read, write)))
        assertEquals(listOf(read, write), DevicePermissionPolicy.runtimePermissions(29))
        assertEquals(DeviceGrantRoute.RUNTIME_PERMISSIONS, DevicePermissionPolicy.grantRoute(29, DeviceAccessLevel.NONE))
        assertEquals(DeviceGrantRoute.NONE, DevicePermissionPolicy.grantRoute(29, DeviceAccessLevel.READ_ONLY))
    }

    @Test
    fun android9AndBelowOnlyNeedRuntimePermissions() {
        assertEquals(DeviceAccessLevel.NONE, DevicePermissionPolicy.evaluate(28, isExternalStorageManager = true, isLegacyStorage = false, grantedPermissions = emptySet()))
        assertEquals(DeviceAccessLevel.READ_ONLY, DevicePermissionPolicy.evaluate(28, isExternalStorageManager = false, isLegacyStorage = false, grantedPermissions = setOf(read)))
        assertEquals(DeviceAccessLevel.FULL, DevicePermissionPolicy.evaluate(28, isExternalStorageManager = false, isLegacyStorage = false, grantedPermissions = setOf(read, write)))
        assertEquals(DeviceAccessLevel.FULL, DevicePermissionPolicy.evaluate(26, isExternalStorageManager = false, isLegacyStorage = false, grantedPermissions = setOf(read, write)))
        assertEquals(listOf(read, write), DevicePermissionPolicy.runtimePermissions(28))
        assertEquals(DeviceGrantRoute.RUNTIME_PERMISSIONS, DevicePermissionPolicy.grantRoute(28, DeviceAccessLevel.NONE))
        assertEquals(DeviceGrantRoute.NONE, DevicePermissionPolicy.grantRoute(28, DeviceAccessLevel.READ_ONLY))
    }

    @Test
    fun deviceWorkspaceSourceEncodesDevicePathsAndIgnoresSafUris() {
        val encoded = DeviceWorkspaceSource.encode("/storage/emulated/0/Documents/项目 A/")
        assertEquals("device:///storage/emulated/0/Documents/项目 A", encoded)
        assertEquals("/storage/emulated/0/Documents/项目 A", DeviceWorkspaceSource.decode(encoded))
        assertTrue(DeviceWorkspaceSource.isDeviceSource(encoded))
        assertNull(DeviceWorkspaceSource.decode("content://com.android.externalstorage.documents/tree/primary%3ADocuments"))
        assertNull(DeviceWorkspaceSource.decode("device://"))
        assertNull(DeviceWorkspaceSource.decode("device://relative/path"))
        assertNull(DeviceWorkspaceSource.decode(null))
    }
}
