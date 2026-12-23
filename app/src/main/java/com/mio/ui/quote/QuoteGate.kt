package com.mio.ui.quote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mio.AppGraph
import com.mio.theme.DeskType
import com.mio.theme.LocalDeskPalette
import com.mio.theme.MonoFamily
import com.mio.ui.QuoteDrag
import com.mio.ui.components.GlassPrompt
import com.mio.ui.settings.SettingsField
import com.mio.ui.settings.SettingsReveal
import com.mio.ui.task.TaskAction
import com.mio.ui.workbench.WindowChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class QuoteDelivery(val payload: QuotePayload, val at: Int?)

/** 一项待插入内容及需要用户决定的地方。 */
internal class QuoteCheck(
    val title: String, val notes: List<String>,
    /** 文件引用的写法；快照为空。 */
    val path: String?,
    val source: String = "", val text: String? = null, val masked: String? = null, val label: String = title,
) {
    var snapshot by mutableStateOf(text != null)
    var mask by mutableStateOf(masked != null)
    var from by mutableStateOf("")
    var to by mutableStateOf("")
    val body: String get() = (if (mask) masked else null) ?: text.orEmpty()
    val lines: Int by lazy { text.orEmpty().trimEnd('\n').count { it == '\n' } + 1 }
    val long: Boolean get() = text != null && (text.length > LONG || lines > LONG_LINES)
    val cut: String get() = if (from.isEmpty() && to.isEmpty()) body else cutLines(body, from.toIntOrNull() ?: 1, to.toIntOrNull() ?: lines)
    val ask: Boolean get() = notes.isNotEmpty() || masked != null || long

    fun token(): String? = if (snapshot && text != null) {
        val part = if (from.isEmpty() && to.isEmpty()) "" else "（截取第 ${from.ifEmpty { "1" }}-${to.ifEmpty { "$lines" }} 行，共 $lines 行）"
        QuoteStore.add(label, source + part + if (mask) "（已隐去敏感内容）" else "", cut)
    } else path?.let(::pathToken)

    companion object { const val LONG = 20_000; const val LONG_LINES = 400; const val MAX = 200_000 }
}

/** 逐项核对路径、项目、权限与敏感内容；只检查文件属性，不读取文件正文。返回无法引用的原因。 */
internal fun checkQuote(item: QuoteItem, project: String): Pair<QuoteCheck?, String?> = when (item) {
    is QuoteItem.Path -> {
        val file = java.io.File(item.root, item.path)
        val name = item.path.substringAfterLast('/')
        val foreign = item.project != project
        val guest = item.guest?.trimEnd('/')
        when {
            !file.exists() -> null to "“$name”已不存在"
            !file.canRead() -> null to "没有读取“$name”的权限"
            foreign && guest == null -> null to "“$name”在当前会话无法访问的目录里"
            else -> QuoteCheck(item.path, buildList {
                if (foreign) add("来自“${item.projectName}”，不是当前会话的项目。将使用完整路径，不会切换项目。")
                if (privatePath(item.path)) add("文件可能包含凭据，Agent 读取后会看到其中内容。")
                if (item.unsaved != null) add("有未保存的编辑。可以引用当前编辑内容，或让 Agent 读取已保存的文件。")
            }, if (foreign) "$guest/${item.path}" else item.path, "${item.path}（未保存的编辑）", item.unsaved,
                item.unsaved?.let { text -> maskSecrets(text).takeIf { it != text } }, name) to null
        }
    }
    is QuoteItem.Snippet -> if (item.text.isBlank()) null to "没有可引用的内容" else {
        val text = com.mio.ports.plainOutput(item.text)
        QuoteCheck(item.label, if (item.project != null && item.project != project) listOf("来自另一个项目，将只附上这段内容。") else emptyList(), null, item.source, text,
            maskSecrets(text).takeIf { it != text }) to null
    }
}

@Composable
internal fun QuoteGate(graph: AppGraph, drag: QuoteDrag) {
    var asking by remember { mutableStateOf<Pair<QuoteDelivery, List<QuoteCheck>>?>(null) }
    var ready by remember { mutableStateOf<Pair<Int?, List<String>>?>(null) }
    LaunchedEffect(drag.delivery) {
        val delivery = drag.delivery ?: return@LaunchedEffect
        val thread = graph.threads.thread(graph.threads.selectedThreadId.value)
        if (thread == null) { graph.shell.showToast("请先打开对话"); drag.delivery = null; return@LaunchedEffect }
        val results = withContext(Dispatchers.IO) { delivery.payload.items.map { checkQuote(it, thread.projectId) } }
        results.mapNotNull { it.second }.firstOrNull()?.let { graph.shell.showToast(it) }
        val checks = results.mapNotNull { it.first }
        if (checks.any { it.ask }) asking = delivery to checks
        else if (checks.isNotEmpty()) ready = delivery.at to checks.mapNotNull { it.token() }
        drag.delivery = null
    }
    LaunchedEffect(ready) {
        val (at, tokens) = ready ?: return@LaunchedEffect
        // 会话收起时先展开，等输入框就绪再写入。
        graph.shell.revealChat()
        val target = withTimeoutOrNull(2000) { snapshotFlow { drag.target }.first { it != null } }
        if (target == null) graph.shell.showToast("当前对话暂时不能输入") else target.insert(tokens, at)
        ready = null
    }
    asking?.let { (delivery, checks) -> QuotePrompt(checks, { asking = null }) { ready = delivery.at to it } }
}

@Composable
private fun QuotePrompt(checks: List<QuoteCheck>, dismiss: () -> Unit, done: (List<String>) -> Unit) {
    val palette = LocalDeskPalette.current
    var accepted by remember { mutableStateOf(false) }
    val fits = checks.all { !it.snapshot || it.text == null || it.cut.length <= QuoteCheck.MAX }
    GlassPrompt({ dismiss(); if (accepted) done(checks.mapNotNull { it.token() }) }, { Text("引用到对话") }, {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            checks.filter { it.ask }.forEach { check ->
                Text(check.title, color = palette.textPrimary, fontSize = DeskType.body, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                check.notes.forEach { Text(it, color = palette.textSecondary, fontSize = DeskType.detail) }
                if (check.text != null && check.path != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WindowChip("当前编辑内容", check.snapshot) { check.snapshot = true }
                    WindowChip("已保存的文件", !check.snapshot) { check.snapshot = false }
                }
                SettingsReveal(check.snapshot && check.masked != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("内容里可能有密钥或密码。", color = palette.approval, fontSize = DeskType.detail)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            WindowChip("隐去后引用", check.mask) { check.mask = true }
                            WindowChip("保留原文", !check.mask) { check.mask = false }
                        }
                    }
                }
                SettingsReveal(check.snapshot && check.long) { CutRange(check) }
            }
        }
    }, { close -> TaskAction("引用", enabled = fits) { accepted = true; close() } }, { close -> TaskAction("取消", palette.textSecondary, onClick = close) })
}

@Composable
private fun CutRange(check: QuoteCheck) {
    val palette = LocalDeskPalette.current
    val total = check.lines
    fun pick(from: String, to: String) { check.from = from; check.to = to }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("内容较长（${quoteSize(check.text.orEmpty())}），请选择范围。", color = palette.textSecondary, fontSize = DeskType.detail)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WindowChip("全部", check.from.isEmpty() && check.to.isEmpty()) { pick("", "") }
            WindowChip("开头 200 行", check.from == "1" && check.to == "200") { pick("1", "200") }
            WindowChip("最后 200 行", check.from == "${maxOf(1, total - 199)}" && check.to == "$total") { pick("${maxOf(1, total - 199)}", "$total") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            SettingsField("从第几行", check.from, { check.from = it.filter(Char::isDigit).take(9) }, Modifier.weight(1f), placeholder = "1", keyboardType = KeyboardType.Number)
            SettingsField("到第几行", check.to, { check.to = it.filter(Char::isDigit).take(9) }, Modifier.weight(1f), placeholder = "$total", keyboardType = KeyboardType.Number)
        }
        val cut = check.cut
        Text("将引用 ${quoteSize(cut)}" + if (cut.length > QuoteCheck.MAX) "，超过上限，请缩小范围" else "", color = if (cut.length > QuoteCheck.MAX) palette.danger else palette.textMuted, fontSize = DeskType.caption)
        Text(cut.take(600), color = palette.textMuted, fontSize = DeskType.caption, fontFamily = MonoFamily, maxLines = 5, overflow = TextOverflow.Ellipsis)
    }
}
