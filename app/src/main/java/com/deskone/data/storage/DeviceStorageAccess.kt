package com.deskone.data.storage

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 设备共享存储访问权限封装。
 * Android 11+ 使用“所有文件访问权限”（Environment.isExternalStorageManager）；Android 10 及以下使用传统运行时权限。
 * 这里只负责用户主动浏览设备目录所需权限，不改变 Agent 运行时挂载，也不把整机文件权限交给 Agent。
 */
class DeviceStorageAccess(context: Context) {
    private val app = context.applicationContext
    private val _state = MutableStateFlow(readState())
    val state: StateFlow<DeviceAccessState> = _state.asStateFlow()

    /** 返回当前授权状态；应用从系统设置返回后由生命周期回调触发重新查询。 */
    fun refresh(): DeviceAccessState = readState().also { _state.value = it }

    /**
     * 打开系统“所有文件访问权限”页（Android 11+）。
     * 优先使用带当前包名 URI 的应用专属页，厂商不支持时回退到全局列表页；都不可用返回 false 由界面提示。
     */
    fun openAllFilesAccessSettings(): Boolean {
        if (!DevicePermissionPolicy.usesAllFilesAccess(Build.VERSION.SDK_INT)) return false
        val appPage = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${app.packageName}"),
        )
        if (launchSettings(appPage)) return true
        return launchSettings(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }

    private fun launchSettings(intent: Intent): Boolean = try {
        // 控制器持有 Application Context，跳系统设置需要 NEW_TASK。
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    @Suppress("DEPRECATION")
    @SuppressLint("NewApi")
    private fun readState(): DeviceAccessState {
        val sdk = Build.VERSION.SDK_INT
        val manager = if (sdk >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            false
        }
        val legacy = if (sdk >= Build.VERSION_CODES.Q) {
            runCatching { Environment.isExternalStorageLegacy() }.getOrDefault(true)
        } else {
            true
        }
        val runtime = DevicePermissionPolicy.runtimePermissions(sdk)
        val granted = runtime.filterTo(HashSet()) { permission ->
            runCatching { app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        }
        val level = DevicePermissionPolicy.evaluate(sdk, manager, legacy, granted)
        return DeviceAccessState(
            level = level,
            sdkLevel = sdk,
            runtimePermissions = runtime,
            route = DevicePermissionPolicy.grantRoute(sdk, level),
            restrictedByScopedStorage = sdk == Build.VERSION_CODES.Q && !legacy && level == DeviceAccessLevel.NONE,
        )
    }
}
