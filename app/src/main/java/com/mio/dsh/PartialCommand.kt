package com.mio.dsh

private val commandField = Regex(""""(?:command|cmd|script|command_line|CommandLine)"\s*:\s*"""")

// 流式参数可能尚未闭合，只取已到达的首行，避免把后续脚本误作摘要。
internal fun partialCommand(raw: String): String {
    val prefix = raw.take(8192)
    val start = commandField.find(prefix)?.range?.last?.plus(1) ?: return ""
    val line = StringBuilder()
    var escaped = false
    for (ch in prefix.substring(start)) {
        if (line.length >= 240 || ch == '\n' || ch == '\r') break
        if (escaped) {
            if (ch == 'n' || ch == 'r') break
            line.append(if (ch == 't') ' ' else ch)
            escaped = false
        } else when (ch) {
            '\\' -> escaped = true
            '"' -> break
            else -> line.append(ch)
        }
    }
    return line.toString().trim()
}
