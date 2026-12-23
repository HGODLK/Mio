package com.mio.task

import com.mio.core.model.AgentBackend
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class TaskModelsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(text: String, id: ZoneId = zone) = ZonedDateTime.of(java.time.LocalDateTime.parse(text), id).toInstant().toEpochMilli()
    private fun plan(repeat: Repeat, zone: String = "Asia/Shanghai") = TaskPlan("计划", "p", AgentBackend.CODEX, "做事", zone = zone, repeat = repeat, hour = 9)
    private fun run(state: RunState = RunState.RUNNING) = TaskRun("p", "t", AgentBackend.CODEX, "标题", "做事", state = state)

    @Test fun 每天和每周按计划时区计算() {
        assertEquals(listOf(at("2026-03-02T09:00"), at("2026-03-03T09:00")), plan(Repeat.DAILY).times(at("2026-03-01T09:00"), 2))
        // 2026-03-02 是周一。
        assertEquals(listOf(at("2026-03-02T09:00"), at("2026-03-06T09:00"), at("2026-03-09T09:00")),
            plan(Repeat.WEEKLY).copy(days = setOf(1, 5)).times(at("2026-03-01T00:00"), 3))
        assertTrue(plan(Repeat.WEEKLY).times(at("2026-03-01T00:00"), 3).isEmpty())
    }

    @Test fun 夏令时跳过的时刻顺延且不重复() {
        val ny = ZoneId.of("America/New_York")
        val times = plan(Repeat.DAILY, "America/New_York").copy(hour = 2, minute = 30).times(at("2026-03-07T12:00", ny), 2)
        assertEquals(listOf(at("2026-03-08T03:30", ny), at("2026-03-09T02:30", ny)), times)
    }

    @Test fun 一次性计划和间隔下限() {
        val once = plan(Repeat.ONCE).copy(date = "2026-03-02")
        assertEquals(listOf(at("2026-03-02T09:00")), once.times(at("2026-03-01T00:00"), 3))
        assertTrue(once.times(at("2026-03-02T09:00"), 3).isEmpty())
        assertTrue(plan(Repeat.ONCE).copy(date = "明天").times(0, 1).isEmpty())
        assertTrue(plan(Repeat.DAILY, "火星").times(0, 1).isEmpty())
        val step = plan(Repeat.INTERVAL).copy(intervalMinutes = 1, anchor = 0).times(0, 2)
        assertEquals(15 * 60_000L, step[1] - step[0])
    }

    @Test fun 错过合并且上次未结束时跳过() {
        val daily = plan(Repeat.DAILY).copy(handled = at("2026-03-01T10:00"))
        assertNull(planAction(daily, emptyList(), at("2026-03-02T08:00")))
        assertEquals(PlanAction.Run(at("2026-03-02T09:00")), planAction(daily, emptyList(), at("2026-03-02T09:10")))
        val late = planAction(daily, emptyList(), at("2026-03-04T12:00")) as PlanAction.Skip
        assertEquals(at("2026-03-04T09:00"), late.at)
        assertTrue(late.reason.contains("2 次"))
        assertTrue(planAction(daily, emptyList(), at("2026-03-02T09:01"), resumed = true) is PlanAction.Skip)
        assertTrue(planAction(daily, listOf(run().copy(plan = daily.id)), at("2026-03-02T09:01")) is PlanAction.Skip)
        assertNull(planAction(daily.copy(enabled = false), emptyList(), at("2026-03-02T09:01")))
    }

    @Test fun 记录往返一致且重启后不当作完成() {
        val file = File(Files.createTempDirectory("tasks").toFile(), "tasks.json")
        val goal = TaskGoal(listOf(TaskCheck(CheckKind.TEST, "gradle test"), TaskCheck(CheckKind.FILE, path = "out/*.apk")), autoFix = true)
        val store = TaskStore(file)
        val done = run(RunState.PASSED).copy(goal = goal, results = listOf(CheckResult("a", CheckStatus.PASSED, exitCode = 0)), events = listOf(TaskEvent(1, "x")), baseline = mapOf("a" to "1:2"))
        val saved = plan(Repeat.WEEKLY).copy(days = setOf(1), goal = goal)
        store.put(done); store.put(run()); store.put(run(RunState.QUEUED))
        store.edit { it.copy(plans = listOf(saved), templates = mapOf("p" to listOf(TaskTemplate("模板", goal)))) }
        val again = TaskStore(file).state.value
        assertEquals(done, again.runs.last())
        assertEquals(listOf(RunState.BLOCKED, RunState.UNKNOWN), again.runs.take(2).map { it.state })
        assertEquals(saved, again.plans.single())
        assertEquals(goal, again.templates.getValue("p").single().goal)
    }

    @Test fun 同一预定时间只登记一次() {
        val file = File(Files.createTempDirectory("tasks").toFile(), "tasks.json")
        val item = run(RunState.QUEUED).copy(plan = "x", dueAt = 5)
        assertTrue(TaskStore(file).claim(item))
        assertFalse(TaskStore(file).claim(item.copy(id = "other")))
    }

    @Test fun 路径不能离开工作区() {
        assertFalse(TaskCheck(CheckKind.FILE, path = "../x").valid)
        assertFalse(TaskCheck(CheckKind.FILE, path = "/etc/passwd").valid)
        assertFalse(TaskCheck(CheckKind.BUILD, "make", "a/../../b").valid)
        assertTrue(pathPattern("app/build/**/*.apk").matches("app/build/x.apk"))
        assertTrue(pathPattern("app/build/**/*.apk").matches("app/build/a/b/x.apk"))
        assertFalse(pathPattern("app/*.apk").matches("app/a/x.apk"))
        assertTrue(pathPattern("*.apk").matches("a/b/x.apk"))
    }
}
