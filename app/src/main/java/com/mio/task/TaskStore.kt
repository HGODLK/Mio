package com.mio.task

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class TaskBook(
    val runs: List<TaskRun> = emptyList(),
    val plans: List<TaskPlan> = emptyList(),
    /** 项目编号 → 已保存的完成条件模板。 */
    val templates: Map<String, List<TaskTemplate>> = emptyMap(),
)

internal data class TaskTemplate(val name: String, val goal: TaskGoal)

/** 任务、计划与模板的唯一持久记录。计划触发前先落盘登记，避免重启后重复执行。 */
internal class TaskStore(
    private val file: File,
    private val keep: Int = 200,
    /** 普通更新可异步落盘；登记计划时始终同步写入。 */
    private val later: (Runnable) -> Unit = { it.run() },
) {
    private val _state = MutableStateFlow(load())
    val state: StateFlow<TaskBook> = _state.asStateFlow()

    fun run(id: String) = _state.value.runs.find { it.id == id }
    fun plan(id: String) = _state.value.plans.find { it.id == id }

    @Synchronized fun edit(change: (TaskBook) -> TaskBook) {
        val next = change(_state.value).trimmed()
        if (next == _state.value) return
        _state.value = next
        later { flush() }
    }

    private var saved = _state.value

    /** 合并连续更新，只写最新一份。 */
    @Synchronized fun flush() {
        val book = _state.value
        if (book === saved) return
        save(book)
        saved = book
    }

    fun put(run: TaskRun) = edit { book -> book.copy(runs = listOf(run) + book.runs.filterNot { it.id == run.id }) }

    /** 只更新仍存在的记录，返回更新后的值。 */
    fun update(id: String, change: (TaskRun) -> TaskRun): TaskRun? {
        edit { book -> book.copy(runs = book.runs.map { if (it.id == id) change(it) else it }) }
        return run(id)
    }

    fun updatePlan(id: String, change: (TaskPlan) -> TaskPlan) =
        edit { book -> book.copy(plans = book.plans.map { if (it.id == id) change(it) else it }) }

    /** 同一计划的同一预定时间只登记一次。 */
    @Synchronized fun claim(run: TaskRun): Boolean {
        if (run.plan != null && run.dueAt != null && _state.value.runs.any { it.plan == run.plan && it.dueAt == run.dueAt }) return false
        put(run)
        // 没有落盘就不执行，否则重启后可能重复触发。
        if (runCatching { flush() }.isSuccess) return true
        edit { book -> book.copy(runs = book.runs.filterNot { it.id == run.id }) }
        return false
    }

    private fun TaskBook.trimmed(): TaskBook {
        if (runs.size <= keep) return this
        val old = runs.filter { it.state.ended }.sortedByDescending { it.createdAt }.drop(keep).map { it.id }.toSet()
        return copy(runs = runs.filterNot { it.id in old })
    }

    private fun save(book: TaskBook) {
        file.parentFile?.mkdirs()
        val root = JSONObject().put("runs", JSONArray(book.runs.map { it.json() })).put("plans", JSONArray(book.plans.map { it.json() }))
            .put("templates", JSONObject().also { all -> book.templates.forEach { (project, rows) ->
                all.put(project, JSONArray(rows.map { JSONObject().put("name", it.name).put("goal", it.goal.json()) }))
            } })
        val temp = File(file.path + ".tmp")
        temp.outputStream().use { out -> out.write(root.toString().toByteArray()); out.fd.sync() }
        check(temp.renameTo(file) || run { file.delete(); temp.renameTo(file) }) { "任务记录保存失败" }
    }

    private fun load(): TaskBook {
        if (!file.isFile) return TaskBook()
        val root = runCatching { JSONObject(file.readText()) }.getOrElse {
            // 损坏的记录留作排查，不直接覆盖。
            file.renameTo(File(file.path + ".broken"))
            return TaskBook()
        }
        fun <T> rows(key: String, read: (JSONObject) -> T) =
            root.optJSONArray(key)?.objects()?.mapNotNull { runCatching { read(it) }.getOrNull() }.orEmpty()
        return TaskBook(
            // 进程中断时仍在进行的运行，重连核对前不能当作完成。
            runs = rows("runs", TaskRun::of).map { run ->
                if (run.state.active) run.copy(state = if (run.state == RunState.QUEUED) RunState.BLOCKED else RunState.UNKNOWN,
                    reason = "应用重启，尚未核对") else run
            },
            plans = rows("plans", TaskPlan::of),
            templates = root.optJSONObject("templates")?.let { all -> all.keys().asSequence().associateWith { key ->
                all.getJSONArray(key).objects().mapNotNull { runCatching { TaskTemplate(it.getString("name"), TaskGoal.of(it.getJSONObject("goal"))) }.getOrNull() }
            } }.orEmpty(),
        )
    }
}
