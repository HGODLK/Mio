package com.mio.state

import android.content.Context

internal object WorkbenchPreferences {
    private lateinit var prefs: android.content.SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences("workbench_options", Context.MODE_PRIVATE)
        Preference.entries.forEach { it.load(prefs) }
    }

    var enterApproval: Boolean
        get() = prefs.getBoolean("enterApproval", true)
        set(value) = prefs.edit().putBoolean("enterApproval", value).apply()

    var autoClean: Boolean
        get() = prefs.getBoolean("autoClean", true)
        set(value) = prefs.edit().putBoolean("autoClean", value).apply()

    var baud: Int
        get() = prefs.getInt("baud", 115200)
        set(value) = prefs.edit().putInt("baud", value).apply()
}
