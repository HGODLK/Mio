package com.mio.state.exit

import android.content.Context
import android.content.SharedPreferences

/** 用户主动退出的持久标记。存在时，任何后台入口都不得启动容器或发任务通知，直到用户手动重开。 */
object ExitMarker {
    private var prefs: SharedPreferences? = null
    @Volatile var exited: Boolean = false
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("mio_exit", Context.MODE_PRIVATE).also { exited = it.getBoolean("exited", false) }
    }

    /** 必须在停止任何组件之前落盘，因此同步提交。 */
    internal fun set(value: Boolean) {
        exited = value
        prefs?.edit()?.putBoolean("exited", value)?.commit()
    }
}
