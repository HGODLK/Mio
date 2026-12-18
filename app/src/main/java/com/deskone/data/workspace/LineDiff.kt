package com.deskone.data.workspace

import com.deskone.core.model.DiffLine
import com.deskone.core.model.DiffLineType
import com.deskone.core.model.FileDiff

/** 轻量 LCS 行差异算法，供 Git 变更树、代码差异与工具写操作预览共用。 */
object LineDiff {
    fun compute(path: String, oldText: String, newText: String, isBinary: Boolean = false): FileDiff {
        if (isBinary) return FileDiff(path, emptyList(), 0, 0, isBinary = true)
        val old = splitLines(oldText)
        val new = splitLines(newText)
        val ops = if (old.size.toLong() * new.size.toLong() <= 4_000_000L) {
            lcsOps(old, new)
        } else {
            fallbackOps(old, new)
        }
        val lines = ArrayList<DiffLine>(ops.size)
        var oldNo = 1
        var newNo = 1
        var added = 0
        var deleted = 0
        ops.forEach { op ->
            when (op.kind) {
                DiffLineType.CONTEXT -> {
                    lines += DiffLine(op.kind, oldNo++, newNo++, op.text)
                }
                DiffLineType.DELETED -> {
                    lines += DiffLine(op.kind, oldNo++, null, op.text)
                    deleted++
                }
                DiffLineType.ADDED -> {
                    lines += DiffLine(op.kind, null, newNo++, op.text)
                    added++
                }
            }
        }
        return FileDiff(path = path, lines = lines, added = added, deleted = deleted)
    }

    private data class Op(val kind: DiffLineType, val text: String)

    private fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val parts = normalized.split('\n')
        return if (parts.isNotEmpty() && parts.last().isEmpty()) parts.dropLast(1) else parts
    }

    private fun lcsOps(old: List<String>, new: List<String>): List<Op> {
        val n = old.size
        val m = new.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (old[i] == new[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val ops = ArrayList<Op>(n + m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                old[i] == new[j] -> {
                    ops += Op(DiffLineType.CONTEXT, old[i]); i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    ops += Op(DiffLineType.DELETED, old[i]); i++
                }
                else -> {
                    ops += Op(DiffLineType.ADDED, new[j]); j++
                }
            }
        }
        while (i < n) ops += Op(DiffLineType.DELETED, old[i++])
        while (j < m) ops += Op(DiffLineType.ADDED, new[j++])
        return ops
    }

    private fun fallbackOps(old: List<String>, new: List<String>): List<Op> {
        var prefix = 0
        while (prefix < old.size && prefix < new.size && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < old.size - prefix && suffix < new.size - prefix &&
            old[old.lastIndex - suffix] == new[new.lastIndex - suffix]) suffix++
        return buildList {
            for (i in 0 until prefix) add(Op(DiffLineType.CONTEXT, old[i]))
            for (i in prefix until old.size - suffix) add(Op(DiffLineType.DELETED, old[i]))
            for (i in prefix until new.size - suffix) add(Op(DiffLineType.ADDED, new[i]))
            for (i in old.size - suffix until old.size) add(Op(DiffLineType.CONTEXT, old[i]))
        }
    }

    fun changedNewLineNumbers(diff: FileDiff): Set<Int> =
        diff.lines.mapNotNull { line -> if (line.type != DiffLineType.CONTEXT) line.newLine else null }.toSet()
}