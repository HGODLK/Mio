package com.deskone.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import com.deskone.theme.DeskPalette

/** 轻量语法着色：注释、字符串、数字、常见关键字；不执行代码，也不为每行创建组件。 */
object CodeHighlighter {
    private val keywords = mapOf(
        "kotlin" to setOf("fun", "val", "var", "class", "object", "interface", "data", "sealed", "when", "if", "else", "for", "while", "return", "import", "package", "null", "true", "false", "is", "in", "as", "by", "override", "private", "public", "internal", "suspend", "try", "catch", "finally", "throw"),
        "java" to setOf("class", "interface", "public", "private", "protected", "static", "final", "void", "int", "long", "boolean", "if", "else", "for", "while", "return", "new", "try", "catch", "finally", "throw", "import", "package", "null", "true", "false"),
        "python" to setOf("def", "class", "if", "elif", "else", "for", "while", "in", "not", "and", "or", "return", "import", "from", "as", "try", "except", "finally", "with", "lambda", "None", "True", "False", "yield", "async", "await", "pass", "raise"),
        "js" to setOf("function", "const", "let", "var", "class", "if", "else", "for", "while", "return", "import", "export", "from", "new", "null", "true", "false", "async", "await", "try", "catch", "finally", "throw", "typeof", "instanceof"),
        "shell" to setOf("if", "then", "else", "elif", "fi", "for", "while", "do", "done", "case", "esac", "function", "return", "export", "local", "echo", "cd", "source", "set"),
        "json" to setOf("true", "false", "null"),
        "sql" to setOf("select", "from", "where", "join", "left", "right", "inner", "outer", "on", "group", "by", "order", "limit", "insert", "into", "values", "update", "set", "delete", "create", "table", "as", "and", "or", "not", "null"),
    )
    private val extraKeywords = setOf("true", "false", "null", "None", "True", "False")
    private val token = Regex("""//[^\n]*|/\*[\s\S]*?\*/|#[^\n]*|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`(?:\\.|[^`\\])*`|\b\d+(?:\.\d+)?\b|\b[A-Za-z_][A-Za-z0-9_]*\b""")

    fun highlight(text: String, language: String, palette: DeskPalette): AnnotatedString {
        val lang = normalize(language)
        if (text.length > 60_000 || lang == "text" || lang == "plain") return AnnotatedString(text)
        val words = keywords[lang].orEmpty()
        return buildAnnotatedString {
            var cursor = 0
            for (match in token.findAll(text)) {
                if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
                val value = match.value
                val style = when {
                    value.startsWith("//") || value.startsWith("/*") || value.startsWith("#") ->
                        SpanStyle(color = palette.textMuted, fontStyle = FontStyle.Italic)
                    value.startsWith("\"") || value.startsWith("'") || value.startsWith("`") -> SpanStyle(color = palette.agyAccent)
                    value.firstOrNull()?.isDigit() == true -> SpanStyle(color = palette.approval)
                    value in words || value in extraKeywords -> SpanStyle(color = palette.dshAccent)
                    else -> null
                }
                if (style != null) withStyle(style) { append(value) } else append(value)
                cursor = match.range.last + 1
            }
            if (cursor < text.length) append(text.substring(cursor))
        }
    }

    private fun normalize(language: String): String = when (language.trim().lowercase().substringBefore(' ')) {
        "kt", "kts", "kotlin" -> "kotlin"
        "java" -> "java"
        "py", "python", "python3" -> "python"
        "js", "javascript", "jsx", "ts", "typescript", "tsx" -> "js"
        "sh", "bash", "shell", "zsh", "console" -> "shell"
        "json", "jsonc" -> "json"
        "sql" -> "sql"
        "", "txt", "text", "plaintext", "plain", "log" -> "text"
        else -> language.trim().lowercase()
    }
}
