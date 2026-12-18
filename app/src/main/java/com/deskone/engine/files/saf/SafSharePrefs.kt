// Modified for DeskOne: 第一版不提供 SAF 文档共享，只保留运行时状态读取与最小锁接口。

package com.deskone.engine.files.saf

import android.content.Context

class SafSharePrefs private constructor(context: Context) {
    val state = SafShareState()

    fun setWorkspace(enabled: Boolean) = Unit
    fun setRootMaintenance(enabled: Boolean, checkStopped: () -> Unit, onEnabled: () -> Unit) = Unit
    fun <T> withRootMutation(action: () -> T): T = action()

    companion object {
        @Volatile
        private var instance: SafSharePrefs? = null

        fun get(context: Context): SafSharePrefs = instance ?: synchronized(this) {
            instance ?: SafSharePrefs(context.applicationContext).also { instance = it }
        }

        fun authority(context: Context): String = "${context.packageName}.documents"
        fun notifyRootsChanged(context: Context) = Unit
    }
}

class SafShareState {
    var workspaceEnabled: Boolean = false
    var rootMaintenanceEnabled: Boolean = false
    val rootMaintenanceReady: Boolean get() = false
    val runtimeBlocked: Boolean get() = false
    fun beginRootChange() = Unit
    fun endRootChange() = Unit
    fun confirmRootStopped() = Unit
    fun requestClose(scope: String): AutoCloseable = AutoCloseable {}
    fun requireRuntimeAvailable() = Unit
}
