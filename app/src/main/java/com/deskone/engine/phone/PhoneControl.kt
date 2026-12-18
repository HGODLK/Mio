// Modified for DeskOne: 手机控制保持关闭的最小空实现。

package com.deskone.engine.phone

import android.content.Context
import java.io.File

data class PhoneLiveTask(val id: Long, val paused: Boolean = false)

class PhoneBackground {
    fun previewTarget(@Suppress("UNUSED_PARAMETER") taskId: Long): Any? = null
}

/** DeskOne 不启用手机控制；所有入口保持关闭，不申请无障碍、Shizuku 或 ADB。 */
class PhoneControl private constructor() {
    val background = PhoneBackground()

    fun prepareLaunch(@Suppress("UNUSED_PARAMETER") rootfs: File, @Suppress("UNUSED_PARAMETER") safe: Boolean, @Suppress("UNUSED_PARAMETER") log: (String) -> Unit): Boolean = false
    fun launched(@Suppress("UNUSED_PARAMETER") mounted: Boolean) = Unit
    fun onEngineReady() = Unit
    fun onEngineStopped() = Unit
    fun hasActiveTask(): Boolean = false
    fun liveTask(): PhoneLiveTask? = null
    fun foregroundLine(@Suppress("UNUSED_PARAMETER") task: PhoneLiveTask): String? = null
    fun stopShownTask(@Suppress("UNUSED_PARAMETER") reason: String, @Suppress("UNUSED_PARAMETER") taskId: Long) = Unit
    fun pauseTask(@Suppress("UNUSED_PARAMETER") taskId: Long, @Suppress("UNUSED_PARAMETER") paused: Boolean) = Unit
    fun reopen(@Suppress("UNUSED_PARAMETER") session: Any?, @Suppress("UNUSED_PARAMETER") extra: Any?) = Unit
    fun taskSession(@Suppress("UNUSED_PARAMETER") taskId: Long): Any? = null

    companion object {
        @Volatile
        private var instance: PhoneControl? = null

        fun get(@Suppress("UNUSED_PARAMETER") context: Context): PhoneControl = instance ?: synchronized(this) {
            instance ?: PhoneControl().also { instance = it }
        }

        fun peek(): PhoneControl? = null
        fun switchedOn(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false
    }
}
