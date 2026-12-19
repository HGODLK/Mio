package com.deskone.motion

import android.content.Context
import androidx.compose.foundation.layout.Column
import com.deskone.ui.components.SpringReveal
import androidx.compose.runtime.*
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalContext
import com.deskone.ui.settings.SettingsCard
import com.deskone.ui.settings.SettingsRow

// 保留原始帧时间，刷新率不能整除时按累计期限选帧。
internal class FrameDeadline {
    private var previous = Long.MIN_VALUE
    private var rate = -1
    private var next = 0.0
    private var delivered = false

    fun allows(time: Long, fps: Int): Boolean {
        if (fps <= 0) {
            rate = 0
            return true
        }
        if (rate != fps || time < previous) next = time.toDouble()
        else if (time == previous) return delivered
        previous = time
        rate = fps
        val interval = 1e9 / fps
        delivered = time + 1000.0 >= next
        if (delivered) next += (1 + kotlin.math.floor((time + 1000.0 - next) / interval)) * interval
        return delivered
    }
}

private val rates = listOf(0, 30, 60, 90, 120)
private var selected by mutableIntStateOf(0)
private fun Context.motionPrefs() = getSharedPreferences("desk_motion", Context.MODE_PRIVATE)

internal fun Context.deskFrameClock(): MonotonicFrameClock {
    DeskMotionDurationScale.reduceMotion = motionPrefs().getBoolean("reduce", false)
    selected = motionPrefs().getInt("fps", 0).takeIf { it in rates } ?: 0
    val system = checkNotNull(AndroidUiDispatcher.CurrentThread[MonotonicFrameClock])
    return object : MonotonicFrameClock {
        private val deadline = FrameDeadline()
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            while (true) {
                var result: R? = null
                val sent = system.withFrameNanos { time ->
                    deadline.allows(time, selected).also { if (it) result = onFrame(time) }
                }
                @Suppress("UNCHECKED_CAST")
                if (sent) return result as R
            }
        }
    }
}

@Composable
internal fun FrameRateSetting() {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    fun label(rate: Int) = if (rate == 0) "跟随屏幕刷新率" else "$rate 帧/秒"
    SettingsCard {
        val reduced = DeskMotionDurationScale.reduceMotion
        SettingsRow("减少动态效果", if (reduced) "已开启" else "已关闭", onClick = {
            DeskMotionDurationScale.reduceMotion = !reduced
            context.motionPrefs().edit().putBoolean("reduce", !reduced).apply()
        })
        SettingsRow("界面动画帧率", label(selected), onClick = { expanded = !expanded })
        SpringReveal(visible = expanded) {
            Column {
                rates.forEach { rate ->
                    SettingsRow((if (selected == rate) "✓  " else "") + label(rate), onClick = {
                        selected = rate
                        context.motionPrefs().edit().putInt("fps", rate).apply()
                        expanded = false
                    })
                }
            }
        }
    }
}
