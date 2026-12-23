package com.mio.task

import com.mio.core.model.AgentBackend
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class CheckKind(val label: String) {
    BUILD("构建成功"), TEST("测试通过"), COMMAND("命令退出码"), FILE("文件生成或更新"), CONFIRM("人工确认");
    val runsCommand get() = this == BUILD || this == TEST || this == COMMAND
}

/** 一项完成条件。命令在绑定工作区内执行，[directory] 与 [path] 都相对工作区根目录。 */
internal data class TaskCheck(
    val kind: CheckKind,
    val command: String = "",
    val directory: String = "",
    val exitCode: Int = 0,
    val path: String = "",
    val note: String = "",
    val id: String = UUID.randomUUID().toString(),
) {
    val summary: String get() = when (kind) {
        CheckKind.FILE -> "${kind.label}：$path"
        CheckKind.CONFIRM -> note.ifBlank { kind.label }
        CheckKind.COMMAND -> "$command → $exitCode"
        else -> "${kind.label}：$command"
    }
    val valid: Boolean get() = when (kind) {
        CheckKind.FILE -> path.isNotBlank() && insideWorkspace(path)
        CheckKind.CONFIRM -> true
        else -> command.isNotBlank() && insideWorkspace(directory)
    }

    fun json(): JSONObject = JSONObject().put("kind", kind.name).put("command", command).put("directory", directory)
        .put("exit", exitCode).put("path", path).put("note", note).put("id", id)

    companion object {
        fun of(json: JSONObject) = TaskCheck(CheckKind.valueOf(json.getString("kind")), json.optString("command"),
            json.optString("directory"), json.optInt("exit"), json.optString("path"), json.optString("note"), json.getString("id"))
    }
}

internal fun insideWorkspace(path: String) = !path.startsWith("/") && path.split('/').none { it == ".." }

/** 完成条件组合。自动修复只在同一会话内进行，并受次数和总时限约束。 */
internal data class TaskGoal(
    val checks: List<TaskCheck>,
    val all: Boolean = true,
    val autoFix: Boolean = false,
    val maxFixes: Int = 3,
    val minutes: Int = 60,
) {
    val valid get() = checks.isNotEmpty() && checks.all { it.valid } && maxFixes in 1..20 && minutes in 1..1440
    val summary: String get() = checks.joinToString(if (all) " 且 " else " 或 ") { it.summary }

    fun json(): JSONObject = JSONObject().put("checks", JSONArray(checks.map { it.json() })).put("all", all)
        .put("autoFix", autoFix).put("maxFixes", maxFixes).put("minutes", minutes)

    companion object {
        fun of(json: JSONObject) = TaskGoal(json.getJSONArray("checks").objects().map(TaskCheck::of), json.optBoolean("all", true),
            json.optBoolean("autoFix"), json.optInt("maxFixes", 3), json.optInt("minutes", 60))
    }
}

internal enum class CheckStatus { PASSED, FAILED, WAITING, SKIPPED }

internal data class CheckResult(
    val check: String,
    val status: CheckStatus,
    val detail: String = "",
    val exitCode: Int? = null,
    val millis: Long = 0,
    val log: String = "",
    val files: List<String> = emptyList(),
) {
    fun json(): JSONObject = JSONObject().put("check", check).put("status", status.name).put("detail", detail)
        .put("exit", exitCode ?: JSONObject.NULL).put("millis", millis).put("log", log).put("files", JSONArray(files))

    companion object {
        fun of(json: JSONObject) = CheckResult(json.getString("check"), CheckStatus.valueOf(json.getString("status")),
            json.optString("detail"), if (json.isNull("exit")) null else json.optInt("exit"), json.optLong("millis"),
            json.optString("log"), json.optJSONArray("files")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty())
    }
}

/** 结合全部或任一规则得出结论；人工确认未回答时保持等待。 */
internal fun TaskGoal.verdict(results: List<CheckResult>): CheckStatus {
    val rows = checks.map { check -> results.find { it.check == check.id }?.status ?: CheckStatus.WAITING }
    return when {
        all && rows.all { it == CheckStatus.PASSED } -> CheckStatus.PASSED
        !all && rows.any { it == CheckStatus.PASSED } -> CheckStatus.PASSED
        all && rows.any { it == CheckStatus.FAILED || it == CheckStatus.SKIPPED } -> CheckStatus.FAILED
        rows.any { it == CheckStatus.WAITING } -> CheckStatus.WAITING
        else -> CheckStatus.FAILED
    }
}

/** 后台不能启动时使用固定原因，点按通知即可继续。 */
internal const val BACKGROUND_BLOCKED = "系统不允许在后台启动，点按通知继续"

internal enum class RunState(val label: String) {
    QUEUED("排队中"), RUNNING("进行中"), CHECKING("正在检查"), CONFIRM("等待确认"),
    BLOCKED("需处理"), UNKNOWN("状态待确认"),
    PASSED("已达标"), FINISHED("已结束"), FAILED("未达标"), TIMEOUT("已超时"), STOPPED("已停止"), SKIPPED("已跳过");

    val active get() = this == QUEUED || this == RUNNING || this == CHECKING
    val attention get() = this == CONFIRM || this == BLOCKED || this == UNKNOWN || this == FAILED
    val ended get() = !active && !attention
}

internal data class TaskEvent(val at: Long, val text: String) {
    fun json(): JSONObject = JSONObject().put("at", at).put("text", text)
}

/** 一次运行的完整记录；手动、计划和修复续跑共用。 */
internal data class TaskRun(
    val project: String,
    val thread: String?,
    val backend: AgentBackend,
    val title: String,
    val prompt: String,
    val goal: TaskGoal? = null,
    val plan: String? = null,
    /** 计划的预定时间，与计划编号一起去重。 */
    val dueAt: Long? = null,
    val readOnly: Boolean = false,
    val state: RunState = RunState.RUNNING,
    val reason: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val fixes: Int = 0,
    val delivery: String? = null,
    val results: List<CheckResult> = emptyList(),
    val events: List<TaskEvent> = emptyList(),
    /** 本轮（首次发送或最近一次修复）的起点，早于它的产物不算新证据。 */
    val roundAt: Long = createdAt,
    /** 本轮开始时各文件条件命中的文件及指纹。 */
    val baseline: Map<String, String> = emptyMap(),
    val id: String = UUID.randomUUID().toString(),
) {
    val deadline: Long? get() = goal?.let { g -> startedAt?.plus(g.minutes * 60_000L) }
    val passed get() = results.count { it.status == CheckStatus.PASSED }

    fun json(): JSONObject = JSONObject().put("id", id).put("project", project).put("thread", thread ?: JSONObject.NULL)
        .put("backend", backend.name).put("title", title).put("prompt", prompt).put("goal", goal?.json() ?: JSONObject.NULL)
        .put("plan", plan ?: JSONObject.NULL).put("dueAt", dueAt ?: JSONObject.NULL).put("readOnly", readOnly)
        .put("state", state.name).put("reason", reason).put("createdAt", createdAt).put("startedAt", startedAt ?: JSONObject.NULL)
        .put("endedAt", endedAt ?: JSONObject.NULL).put("fixes", fixes).put("delivery", delivery ?: JSONObject.NULL)
        .put("results", JSONArray(results.map { it.json() })).put("events", JSONArray(events.map { it.json() }))
        .put("baseline", JSONObject(baseline)).put("roundAt", roundAt)

    companion object {
        fun of(json: JSONObject) = TaskRun(
            id = json.getString("id"), project = json.getString("project"), thread = json.text("thread"),
            backend = AgentBackend.valueOf(json.getString("backend")), title = json.optString("title"), prompt = json.optString("prompt"),
            goal = json.optJSONObject("goal")?.let(TaskGoal::of), plan = json.text("plan"), dueAt = json.number("dueAt"),
            readOnly = json.optBoolean("readOnly"), state = RunState.valueOf(json.getString("state")), reason = json.optString("reason"),
            createdAt = json.optLong("createdAt"), startedAt = json.number("startedAt"), endedAt = json.number("endedAt"),
            fixes = json.optInt("fixes"), delivery = json.text("delivery"),
            results = json.optJSONArray("results")?.objects()?.map(CheckResult::of).orEmpty(),
            events = json.optJSONArray("events")?.objects()?.map { TaskEvent(it.getLong("at"), it.getString("text")) }.orEmpty(),
            roundAt = json.optLong("roundAt", json.optLong("createdAt")),
            baseline = json.optJSONObject("baseline")?.let { map -> map.keys().asSequence().associateWith { map.getString(it) } }.orEmpty(),
        )
    }
}

internal enum class Repeat(val label: String) { ONCE("一次"), DAILY("每天"), WEEKLY("每周"), INTERVAL("自定义间隔") }

/** 定时计划。只记录任务内容与来源编号，不保存密钥或任何授权。 */
internal data class TaskPlan(
    val title: String,
    val project: String,
    val backend: AgentBackend,
    val prompt: String,
    val source: ModelSourceRef? = null,
    val model: String? = null,
    val goal: TaskGoal? = null,
    val zone: String,
    val repeat: Repeat = Repeat.DAILY,
    /** 一次执行的本地日期 yyyy-MM-dd。 */
    val date: String = "",
    val hour: Int = 9,
    val minute: Int = 0,
    /** 1 为周一，7 为周日。 */
    val days: Set<Int> = emptySet(),
    val intervalMinutes: Int = 60,
    /** 自定义间隔的起点。 */
    val anchor: Long = System.currentTimeMillis(),
    val network: Boolean = true,
    val charging: Boolean = false,
    val readOnly: Boolean = false,
    /** 指定的已有会话；为空则每次新建。 */
    val thread: String? = null,
    val enabled: Boolean = true,
    val paused: String = "",
    /** 已处理到的预定时间，早于它的不再触发。 */
    val handled: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("title", title).put("project", project).put("backend", backend.name)
        .put("prompt", prompt).put("source", source?.toJson() ?: JSONObject.NULL).put("model", model ?: JSONObject.NULL)
        .put("goal", goal?.json() ?: JSONObject.NULL).put("zone", zone).put("repeat", repeat.name).put("date", date)
        .put("hour", hour).put("minute", minute).put("days", JSONArray(days.sorted())).put("interval", intervalMinutes)
        .put("anchor", anchor).put("network", network).put("charging", charging).put("readOnly", readOnly)
        .put("thread", thread ?: JSONObject.NULL).put("enabled", enabled).put("paused", paused).put("handled", handled)

    companion object {
        fun of(json: JSONObject) = TaskPlan(
            id = json.getString("id"), title = json.optString("title"), project = json.getString("project"),
            backend = AgentBackend.valueOf(json.getString("backend")), prompt = json.optString("prompt"),
            source = ModelSourceRef.fromJson(json.optJSONObject("source")), model = json.text("model"),
            goal = json.optJSONObject("goal")?.let(TaskGoal::of), zone = json.getString("zone"),
            repeat = Repeat.valueOf(json.getString("repeat")), date = json.optString("date"), hour = json.optInt("hour"),
            minute = json.optInt("minute"), days = json.optJSONArray("days")?.let { a -> List(a.length()) { a.getInt(it) }.toSet() }.orEmpty(),
            intervalMinutes = json.optInt("interval", 60), anchor = json.optLong("anchor"), network = json.optBoolean("network", true),
            charging = json.optBoolean("charging"), readOnly = json.optBoolean("readOnly"), thread = json.text("thread"),
            enabled = json.optBoolean("enabled", true), paused = json.optString("paused"), handled = json.optLong("handled"),
        )
    }
}

internal fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
private fun JSONObject.number(key: String): Long? = if (isNull(key)) null else optLong(key)
