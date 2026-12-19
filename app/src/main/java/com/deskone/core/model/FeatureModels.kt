package com.deskone.core.model

import kotlin.math.roundToInt

/** Agent 可读取文件的范围；默认只开放当前工作区。 */
enum class AgentFileAccessMode(val label: String, val detail: String) {
    /** 仅当前工作区（默认，与历史行为一致）。 */
    WORKSPACE_ONLY("仅读取工作区", "Agent 只能读取当前工作区内的文件"),

    /** 工作区 + 设置里维护的全局文件白名单；白名单文件复制进运行环境，设备原文件不动。 */
    SELECTED_FILES("仅读取选择文件", "工作区，加上你在设置里选择的全局文件白名单"),

    /** 通过 PRoot 把手机共享存储原目录挂到 /sdcard 与 /storage，需要系统“所有文件访问权限”。 */
    FULL_DEVICE("全盘读取", "直接读取手机共享存储：/sdcard、/storage（不含 Android/data、Android/obb 与应用私有目录）"),
}

/** 全局文件白名单中的一条：设备 URI 用于重新导入，guestPath 是 Agent 在运行环境里看到的只读副本路径。 */
data class SelectedFileEntry(
    val id: String,
    val uri: String,
    val name: String,
    val guestPath: String,
    val sizeBytes: Long = 0L,
)

/** 提示词注入设置：逐轮前置（全后端通用）与原生系统提示词（由支持的后端直接下发）可分别开关。 */
data class PromptInjectionSettings(
    val perTurnEnabled: Boolean = false,
    val perTurnText: String = "",
    val nativeEnabled: Boolean = false,
    val nativeText: String = "",
) {
    /** 当前实际会发给模型的逐轮前置文本（关闭或空白时不注入）。 */
    val effectivePerTurn: String get() = if (perTurnEnabled) perTurnText.trim() else ""

    /** 当前实际会下发给后端宿主机的原生系统提示词（关闭或空白时不注入）。 */
    val effectiveNative: String get() = if (nativeEnabled) nativeText.trim() else ""
}

/** 整体界面缩放档位：80%–130%，每档 10%，默认 100%。 */
object UiScalePolicy {
    const val MIN_PERCENT = 80
    const val MAX_PERCENT = 130
    const val STEP_PERCENT = 10
    const val DEFAULT_PERCENT = 100
    val STEPS: List<Int> = (MIN_PERCENT..MAX_PERCENT step STEP_PERCENT).toList()

    fun clamp(percent: Int): Int {
        val bounded = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)
        val snapped = ((bounded + STEP_PERCENT / 2) / STEP_PERCENT) * STEP_PERCENT
        return snapped.coerceIn(MIN_PERCENT, MAX_PERCENT)
    }

    fun step(current: Int, delta: Int): Int = clamp(clamp(current) + delta * STEP_PERCENT)

    fun scale(percent: Int): Float = clamp(percent) / 100f

    fun label(percent: Int): String = "${clamp(percent)}%"

    /**
     * 把“在放大后的 LocalDensity 下量到的 dp”还原为真实屏幕 dp：
     * LocalDensity.density 放大 s 倍后，BoxWithConstraints 量到的 maxWidth 会变成真实 dp / s，所以这里乘回 s。
     * 只用于还原已在缩放密度下测得的尺寸，不能对真实尺寸再乘。
     */
    fun unscaledDp(measuredDp: Float, percent: Int): Float = measuredDp * scale(percent)

    /** 供需要取整显示的位置使用（例如设置页标题）。 */
    fun roundedPercent(scale: Float): Int = (scale * 100f).roundToInt().coerceIn(MIN_PERCENT, MAX_PERCENT)
}
