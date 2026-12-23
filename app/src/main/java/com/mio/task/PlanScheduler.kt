package com.mio.task

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import com.mio.DeskOneApplication
import com.mio.core.model.Project
import com.mio.state.exit.ExitMarker
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 系统唤醒可能延后；超过这个时间就按错过处理，交给用户决定是否补跑。 */
private const val LATE_LIMIT = 45 * 60_000L

/** 到点后要做的事，纯逻辑便于验证。 */
internal sealed interface PlanAction {
    data class Run(val at: Long) : PlanAction
    data class Skip(val at: Long, val reason: String) : PlanAction
}

internal fun planAction(plan: TaskPlan, runs: List<TaskRun>, now: Long, resumed: Boolean = false): PlanAction? {
    val due = plan.due(now) ?: return null
    val previous = runs.firstOrNull { it.plan == plan.id && (it.state.active || it.state == RunState.CONFIRM || it.state == RunState.UNKNOWN) }
    val extra = if (due.missed > 0) "，另有 ${due.missed} 次一并错过" else ""
    return when {
        resumed || now - due.at > LATE_LIMIT -> PlanAction.Skip(due.at, "错过预定时间$extra")
        previous != null -> PlanAction.Skip(due.at, "上次运行尚未结束$extra")
        else -> PlanAction.Run(due.at)
    }
}

/** 只向系统登记最近一次唤醒。准时唤醒可用时使用，否则由系统择机，可能晚几分钟。 */
class PlanScheduler internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val center: TaskCenter,
    private val project: (String) -> Project?,
    private val threadValid: (TaskPlan) -> Boolean,
) {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private var job: Job? = null

    val exactAllowed: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    fun start(resumed: Boolean = false) {
        tick(resumed)
        job?.cancel()
        job = scope.launch {
            // 计划增删改后重新登记。
            center.store.state.collect { arm() }
        }
    }

    fun tick(resumed: Boolean = false) {
        if (ExitMarker.exited) return
        val now = System.currentTimeMillis()
        for (plan in center.store.state.value.plans) {
            val action = planAction(plan, center.store.state.value.runs, now, resumed) ?: continue
            val at = when (action) { is PlanAction.Run -> action.at; is PlanAction.Skip -> action.at }
            center.store.updatePlan(plan.id) { it.copy(handled = at, enabled = it.enabled && it.repeat != Repeat.ONCE) }
            val base = TaskRun(plan.project, plan.thread, plan.backend, plan.title, plan.prompt, plan.goal, plan.id, at, plan.readOnly)
            when (action) {
                is PlanAction.Skip -> center.record(base.copy(state = RunState.SKIPPED, reason = action.reason, endedAt = now))
                is PlanAction.Run -> when (val reason = broken(plan)) {
                    null -> when (val missing = constraint(plan)) {
                        null -> center.enqueue(base)
                        else -> center.record(base.copy(state = RunState.BLOCKED, reason = missing))
                    }
                    else -> {
                        center.store.updatePlan(plan.id) { it.copy(enabled = false, paused = reason) }
                        center.record(base.copy(state = RunState.BLOCKED, reason = reason))
                    }
                }
            }
        }
        arm()
    }

    /** 绑定失效时暂停计划，不改用其他 Agent 或会话。 */
    internal fun broken(plan: TaskPlan): String? = when {
        project(plan.project) == null -> "项目已不存在，请重新选择"
        plan.thread != null && !threadValid(plan) -> "绑定的会话已不可用，请重新选择"
        else -> null
    }

    private fun constraint(plan: TaskPlan): String? {
        if (plan.network) {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            val online = manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            if (!online) return "没有网络，联网后可继续"
        }
        if (plan.charging && !context.getSystemService(BatteryManager::class.java).isCharging) return "没有充电，接通电源后可继续"
        return null
    }

    private var armed: Long? = null

    /** 只有存在启用的计划时才接收开机与时间变化，避免无计划时被系统拉起。 */
    private fun listen(enabled: Boolean) {
        val name = android.content.ComponentName(context, PlanReceiver::class.java)
        val target = if (enabled) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val manager = context.packageManager
        if (manager.getComponentEnabledSetting(name) != target)
            manager.setComponentEnabledSetting(name, target, android.content.pm.PackageManager.DONT_KILL_APP)
    }

    fun arm() {
        if (ExitMarker.exited) return
        listen(center.store.state.value.plans.any { it.enabled })
        val now = System.currentTimeMillis()
        val next = center.store.state.value.plans.filter { it.enabled }.mapNotNull { it.times(maxOf(it.handled, now - LATE_LIMIT), 1).firstOrNull() }.minOrNull()
        if (next == armed && next != null && next > now) return
        armed = next
        if (next == null) return alarms.cancel(pending())
        val at = maxOf(next, now + 1000)
        // 准时唤醒到点后，系统允许从后台启动前台服务；普通唤醒不允许。
        if (exactAllowed) runCatching { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending()) }
            .onFailure { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending()) }
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending())
    }

    /** 主动退出：取消已登记的唤醒，重新打开前不再触发。 */
    fun suspendAll() {
        job?.cancel(); job = null; armed = null
        alarms.cancel(pending())
        listen(false)
    }

    private fun pending(): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, PlanReceiver::class.java).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** 时间、时区或唤醒授权变化后强制重新登记。 */
    fun refresh() { armed = null; tick() }

    companion object { const val ACTION = "com.mio.task.PLAN_DUE" }
}

/** 到点、开机、时间或时区变化时核对计划；用户主动退出后全部忽略。 */
class PlanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (ExitMarker.exited) return
        val container = (context.applicationContext as? DeskOneApplication)?.container ?: return
        val pending = goAsync()
        container.scope.launch {
            try {
                kotlinx.coroutines.withTimeoutOrNull(8_000) { container.backgroundGraph()?.plans?.refresh() }
            } finally { pending.finish() }
        }
    }
}
