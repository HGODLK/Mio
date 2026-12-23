package com.mio.task

import com.mio.core.model.Project
import com.mio.engine.runtime.LogRedactor
import kotlinx.coroutines.CancellationException

internal data class CommandResult(val exitCode: Int?, val output: String, val millis: Long, val error: String? = null)

/** 检查所需的外部能力；都限定在绑定工作区内。 */
internal interface CheckHost {
    suspend fun exec(project: Project, command: String, directory: String, timeoutMs: Long): CommandResult
    /** 命中的文件（相对路径）及指纹，指纹为“大小:修改时间”。 */
    suspend fun files(project: Project, pattern: String): Map<String, String>
}

private const val LOG_LIMIT = 4000
private val skippedTests = Regex(
    """(?im)^> Task \S*test\S* (?:UP-TO-DATE|FROM-CACHE|NO-SOURCE|SKIPPED)\s*$|\bno tests (?:ran|found|to run|were executed)\b|\bran 0 tests\b|^collected 0 items|\bTests are skipped\b""")

/** 测试命令退出码为 0 但没有真正执行测试时，不能当作通过。 */
internal fun testsSkipped(output: String): Boolean {
    if (!skippedTests.containsMatchIn(output)) return false
    // 多模块时只要有一个测试任务真正执行过就不算跳过。
    return output.lineSequence().none { Regex("""^> Task \S*:test\S*\s*$""").matches(it) }
}

/** 按命令 → 文件 → 人工的顺序检查；结论已定时不再执行后面的命令。 */
internal suspend fun runChecks(
    host: CheckHost, project: Project, run: TaskRun, goal: TaskGoal,
    remaining: () -> Long, onResult: (CheckResult) -> Unit = {},
): List<CheckResult> {
    val results = ArrayList<CheckResult>()
    for (check in goal.checks.sortedBy { if (it.kind.runsCommand) 0 else if (it.kind == CheckKind.FILE) 1 else 2 }) {
        val settled = results.any { it.status == (if (goal.all) CheckStatus.FAILED else CheckStatus.PASSED) }
        val result = when {
            settled -> CheckResult(check.id, CheckStatus.SKIPPED, if (goal.all) "前一项未通过，未执行" else "已有条件满足，未执行")
            check.kind == CheckKind.CONFIRM -> CheckResult(check.id, CheckStatus.WAITING, "等待你确认")
            check.kind == CheckKind.FILE -> fileResult(host, project, run, check)
            else -> commandResult(host, project, check, remaining())
        }
        results += result
        onResult(result)
    }
    return results
}

private suspend fun commandResult(host: CheckHost, project: Project, check: TaskCheck, timeout: Long): CheckResult {
    if (timeout <= 0) return CheckResult(check.id, CheckStatus.FAILED, "已到总时限，未执行")
    val result = host.exec(project, check.command, check.directory, timeout)
    val log = LogRedactor.redact(result.output.takeLast(LOG_LIMIT)).trim()
    val base = CheckResult(check.id, CheckStatus.FAILED, exitCode = result.exitCode, millis = result.millis, log = log)
    return when {
        result.error != null -> base.copy(detail = result.error)
        result.exitCode != check.exitCode -> base.copy(detail = "退出码 ${result.exitCode}，期望 ${check.exitCode}")
        check.kind == CheckKind.TEST && testsSkipped(result.output) ->
            base.copy(detail = "测试没有真正执行（被跳过或使用了缓存），请在命令中强制重跑")
        else -> base.copy(status = CheckStatus.PASSED, detail = "退出码 ${result.exitCode}")
    }
}

private suspend fun fileResult(host: CheckHost, project: Project, run: TaskRun, check: TaskCheck): CheckResult {
    val started = System.currentTimeMillis()
    val found = try { host.files(project, check.path) } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { return CheckResult(check.id, CheckStatus.FAILED, "无法读取：${error.message}") }
    val fresh = found.filter { (path, mark) -> isFresh(run, path, mark) }.keys.sorted()
    val detail = when {
        fresh.isNotEmpty() -> fresh.take(3).joinToString("、") + if (fresh.size > 3) " 等 ${fresh.size} 个" else ""
        found.isNotEmpty() -> "只找到本轮之前的旧文件"
        else -> "没有匹配的文件"
    }
    return CheckResult(check.id, if (fresh.isEmpty()) CheckStatus.FAILED else CheckStatus.PASSED, detail,
        millis = System.currentTimeMillis() - started, files = fresh.take(20))
}

/** 指纹与本轮开始时不同才算新产物；空文件不算。 */
internal fun isFresh(run: TaskRun, path: String, mark: String): Boolean =
    mark.substringBefore(':') != "0" && run.baseline[path] != mark

/** 与发送并行采集时，去掉本轮开始之后才写入的文件，避免把新产物记成旧的。 */
internal fun baselineBefore(files: Map<String, String>, at: Long) =
    files.filterValues { (it.substringAfter(':').toLongOrNull() ?: 0) < at }

/** 交还给同一会话的失败摘要。 */
internal fun fixPrompt(goal: TaskGoal, results: List<CheckResult>): String = buildString {
    append("以下完成条件未通过，请在当前工作区修复，完成后结束本轮，Mio 会重新检查。\n")
    for (check in goal.checks) {
        val result = results.find { it.check == check.id } ?: continue
        if (result.status != CheckStatus.FAILED) continue
        append("\n- ").append(check.summary).append("\n  结果：").append(result.detail)
        if (result.log.isNotBlank()) append("\n  日志末尾：\n```\n").append(result.log.takeLast(2400)).append("\n```")
    }
}

/** 支持 `*`、`**` 和 `?` 的相对路径匹配；纯文件名匹配任意目录。 */
internal fun pathPattern(pattern: String): Regex {
    val clean = pattern.trim().removePrefix("./")
    val body = StringBuilder(if ('/' in clean) "" else "(?:.*/)?")
    var i = 0
    while (i < clean.length) {
        when {
            clean.startsWith("**/", i) -> { body.append("(?:.*/)?"); i += 3; continue }
            clean.startsWith("**", i) -> { body.append(".*"); i += 2; continue }
            clean[i] == '*' -> body.append("[^/]*")
            clean[i] == '?' -> body.append("[^/]")
            else -> body.append(Regex.escape(clean[i].toString()))
        }
        i++
    }
    return Regex(body.toString())
}
