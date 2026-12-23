package com.mio.ui.quote

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.mio.data.workspace.ChangeBlock
import com.mio.data.workspace.ReviewPatch
import com.mio.engine.runtime.LogRedactor
import com.mio.state.WorkspaceController
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** 引用时的内容快照；原处后来变化不影响它。 */
internal data class Quote(val id: String, val label: String, val source: String, val text: String)

internal sealed interface QuoteItem {
    /** 工作区里的文件或目录；[unsaved] 是拖动时编辑器里尚未保存的内容。 */
    class Path(val project: String, val projectName: String, val root: File, val guest: String?, val path: String, val folder: Boolean, val unsaved: String?) : QuoteItem
    class Snippet(val project: String?, val label: String, val source: String, val text: String) : QuoteItem
}

internal class QuotePayload(val items: List<QuoteItem>) {
    val label: String get() = when (val first = items.first()) {
        is QuoteItem.Path -> first.path.substringAfterLast('/')
        is QuoteItem.Snippet -> first.label
    } + if (items.size > 1) " 等 ${items.size} 项" else ""
    val icon: String get() = (items.first() as? QuoteItem.Path)?.path ?: label.substringBefore(':')
    val folder: Boolean get() = (items.first() as? QuoteItem.Path)?.folder == true
}

private val token = Regex("""@"([^"\n]+) #(q[0-9a-z]+)"(?=\s|$)""")
private val anyReference = Regex("""(?<!\S)@(?:"[^"\n]+"|[^\s@"]+)(?=\s|$)""")

/** 引用在输入框里显示的名称；普通文件引用返回空。 */
internal fun quoteLabel(inner: String): String? = Regex(""" #q[0-9a-z]+$""").find(inner)?.let { inner.substring(0, it.range.first) }

internal object QuoteStore {
    private val quotes = ConcurrentHashMap<String, Quote>()
    private val next = AtomicLong(System.currentTimeMillis())

    /** 草稿里插入的标记；正文留在本地，发送时才展开。 */
    fun add(label: String, source: String, text: String): String {
        val clean = label.replace(Regex("""["\n\r]"""), " ").trim().take(80).ifEmpty { "片段" }
        val quote = Quote("q" + next.incrementAndGet().toString(36), clean, source, text)
        quotes[quote.id] = quote
        return "@\"$clean #${quote.id}\""
    }

    fun restore(items: List<Quote>) = items.forEach { quotes.putIfAbsent(it.id, it) }
    fun used(text: String): List<Quote> = token.findAll(text).mapNotNull { quotes[it.groupValues[2]] }.distinctBy { it.id }.toList()

    /** 丢弃所有草稿都不再使用的快照；[recent] 为撤销保留最近几条。 */
    fun trim(drafts: Collection<String>, recent: Int = 50) {
        val keep = drafts.flatMap(::used).mapTo(HashSet()) { it.id }
        quotes.keys.filter { it !in keep }.sorted().dropLast(recent).forEach(quotes::remove)
    }

    /** 发送前把标记换成编号，并在末尾附上各段来源与正文。 */
    fun expand(text: String): String {
        val items = used(text)
        if (items.isEmpty()) return text
        val number = items.withIndex().associate { it.value.id to it.index + 1 }
        val body = token.replace(text) { m -> number[m.groupValues[2]]?.let { "[引用 $it：${m.groupValues[1]}]" } ?: m.groupValues[1] }
        return body.trimEnd() + items.withIndex().joinToString("") { (index, quote) ->
            val longest = Regex("`+").findAll(quote.text).maxOfOrNull { it.value.length } ?: 0
            val fence = "`".repeat(maxOf(3, longest + 1))
            "\n\n引用 ${index + 1} · ${quote.source}\n$fence\n${quote.text.trimEnd('\n')}\n$fence"
        }
    }
}

/** 普通文件引用的写法。 */
internal fun pathToken(path: String) = if (path.any { it.isWhitespace() }) "@\"$path\"" else "@$path"

/**
 * 按顺序插入引用。[at] 为空时放在光标处并把光标移到后面；指定落点时原光标与选区保持在原来的文字上。
 */
internal fun insertReferences(field: TextFieldValue, tokens: List<String>, at: Int? = null): TextFieldValue {
    if (tokens.isEmpty()) return field
    val text = field.text
    val range = if (at == null) TextRange(field.selection.min, field.selection.max) else {
        // 落点在已有引用中间时放到它后面，不拆开。
        val point = at.coerceIn(0, text.length)
        TextRange(anyReference.findAll(text).firstOrNull { point > it.range.first && point <= it.range.last }?.let { it.range.last + 1 } ?: point)
    }
    val before = if (range.min > 0 && !text[range.min - 1].isWhitespace()) " " else ""
    val after = if (range.max < text.length && text[range.max] == ' ') "" else " "
    val added = before + tokens.joinToString(" ") + after
    val result = text.replaceRange(range.min, range.max, added)
    if (at == null) return TextFieldValue(result, TextRange((range.min + added.length + if (after.isEmpty()) 1 else 0).coerceAtMost(result.length)))
    fun move(offset: Int) = if (offset > range.min || offset == range.min && field.selection.collapsed) offset + added.length else offset
    return TextFieldValue(result, TextRange(move(field.selection.start), move(field.selection.end)))
}

/** 删除一条引用及其后的空格。 */
internal fun removeQuote(text: String, id: String): String =
    token.findAll(text).firstOrNull { it.groupValues[2] == id }?.let { text.removeRange(it.range.first, minOf(text.length, it.range.last + if (text.getOrNull(it.range.last + 1) == ' ') 2 else 1)) } ?: text

/** 遮盖凭据；超长行分段处理，避免日志规则把它截断。 */
internal fun maskSecrets(text: String): String {
    if (text.lineSequence().all { it.length <= LINE }) return LogRedactor.redact(text)
    return text.lineSequence().joinToString("\n") { line -> line.chunked(LINE).joinToString("") { LogRedactor.redact(it) } }
}
private const val LINE = 1900

private val privateNames = Regex("""(?i)(^|/)(\.env(\..*)?|id_(rsa|dsa|ecdsa|ed25519)|.*\.(pem|key|jks|keystore|p12|pfx)|credentials(\.json)?|keystore\.properties|\.netrc|\.npmrc|local\.properties)$""")
internal fun privatePath(path: String) = privateNames.containsMatchIn(path)

/** 过长内容的截取范围，行号从 1 开始、两端都包含。 */
internal fun cutLines(text: String, from: Int, to: Int): String {
    val lines = text.trimEnd('\n').split('\n')
    val start = from.coerceIn(1, lines.size)
    return lines.subList(start - 1, to.coerceIn(start, lines.size)).joinToString("\n")
}

internal fun quoteSize(text: String): String = "${text.trimEnd('\n').count { it == '\n' } + 1} 行 · ${text.length} 字"

internal fun WorkspaceController.quotePath(path: String, folder: Boolean): QuoteItem? {
    val project = currentProject() ?: return null
    return QuoteItem.Path(project.id, project.name, folder(project), project.guestPath, path, folder,
        unsavedDrafts().find { it.project == project.id && it.path == path }?.text)
}

/** 编辑器选区，附路径与行号。 */
internal fun WorkspaceController.quoteCode(path: String, text: String, range: TextRange): QuotePayload? {
    val project = currentProject() ?: return null
    if (range.collapsed || range.max > text.length) return null
    val first = text.substring(0, range.min).count { it == '\n' } + 1
    val picked = text.substring(range.min, range.max)
    val last = first + picked.trimEnd('\n').count { it == '\n' }
    val lines = if (first == last) "$first" else "$first-$last"
    val unsaved = if (path in state.value.dirtyPaths) "（未保存的编辑）" else ""
    return QuotePayload(listOf(QuoteItem.Snippet(project.id, "${path.substringAfterLast('/')}:$lines", "$path 第 $lines 行$unsaved", picked)))
}

internal fun quoteDiff(project: String, patch: ReviewPatch, block: ChangeBlock, note: String): QuotePayload {
    val name = patch.path.name
    val text = buildString {
        append("--- $name\n+++ $name\n@@ -${block.a + 1},${block.endA - block.a} +${block.b + 1},${block.endB - block.b} @@\n")
        for (i in block.a until block.endA) append('-').append(patch.left[i].trimEnd('\n', '\r')).append('\n')
        for (i in block.b until block.endB) append('+').append(patch.right[i].trimEnd('\n', '\r')).append('\n')
    }
    return QuotePayload(listOf(QuoteItem.Snippet(project, "${name.substringAfterLast('/')}: 差异 ${block.b + 1}", "$name 的差异（$note）", text)))
}
