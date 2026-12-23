package com.mio.task

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** 间隔下限，避免计划把前后两次叠在一起。 */
internal const val MIN_INTERVAL_MINUTES = 15

/** [after] 之后的预定时间，按计划自己的时区计算；夏令时跳过的时刻由系统顺延。 */
internal fun TaskPlan.times(after: Long, count: Int): List<Long> {
    val zone = try { ZoneId.of(zone) } catch (_: DateTimeException) { return emptyList() }
    val time = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    val start = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
    fun at(day: LocalDate) = day.atTime(time).atZone(zone).toInstant().toEpochMilli()
    return when (repeat) {
        Repeat.ONCE -> runCatching { at(LocalDate.parse(date)) }.getOrNull()?.takeIf { it > after }?.let(::listOf).orEmpty()
        Repeat.DAILY -> generateSequence(start) { it.plusDays(1) }.map(::at).filter { it > after }.take(count).toList()
        Repeat.WEEKLY -> if (days.isEmpty()) emptyList() else generateSequence(start) { it.plusDays(1) }
            .filter { it.dayOfWeek.value in days }.map(::at).filter { it > after }.take(count).toList()
        Repeat.INTERVAL -> {
            val step = intervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES) * 60_000L
            val first = if (after < anchor) anchor + step else anchor + ((after - anchor) / step + 1) * step
            List(count) { first + it * step }
        }
    }
}

/** 已到点但还没处理的预定时间。积压多次只补报最近一次，其余计入错过数量。 */
internal data class DueTime(val at: Long, val missed: Int)

internal fun TaskPlan.due(now: Long): DueTime? {
    if (!enabled) return null
    var last: Long? = null
    var count = 0
    var cursor = handled
    while (count < 1000) {
        val next = times(cursor, 1).firstOrNull()?.takeIf { it <= now } ?: break
        last = next
        cursor = next
        count++
    }
    return last?.let { DueTime(it, count - 1) }
}
