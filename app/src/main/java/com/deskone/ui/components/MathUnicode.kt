package com.deskone.ui.components

/** 轻量 LaTeX 数学排版：常见符号、分数、根号、上下标转成可选中复制的 Unicode 文本，不执行任何输入。 */
object MathUnicode {
    private val symbols = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "theta" to "θ",
        "lambda" to "λ", "mu" to "μ", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "phi" to "φ",
        "omega" to "ω", "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Pi" to "Π",
        "Sigma" to "Σ", "Phi" to "Φ", "Omega" to "Ω",
        "times" to "×", "div" to "÷", "pm" to "±", "mp" to "∓", "cdot" to "·", "le" to "≤", "leq" to "≤",
        "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠", "approx" to "≈", "equiv" to "≡",
        "infty" to "∞", "sum" to "∑", "prod" to "∏", "int" to "∫", "partial" to "∂", "nabla" to "∇",
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "Rightarrow" to "⇒", "in" to "∈", "notin" to "∉",
        "subset" to "⊂", "subseteq" to "⊆", "cup" to "∪", "cap" to "∩", "forall" to "∀", "exists" to "∃",
        "cdots" to "⋯", "ldots" to "…", "dots" to "…", "quad" to " ", "qquad" to "  ",
    )
    private val superscripts = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶', '7' to '⁷',
        '8' to '⁸', '9' to '⁹', '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
        'n' to 'ⁿ', 'i' to 'ⁱ', 'x' to 'ˣ', 'y' to 'ʸ',
    )
    private val subscripts = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅', '6' to '₆', '7' to '₇',
        '8' to '₈', '9' to '₉', '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
        'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ', 'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ',
        'n' to 'ₙ', 'o' to 'ₒ', 'p' to 'ₚ', 'r' to 'ᵣ', 's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ', 'v' to 'ᵥ', 'x' to 'ₓ',
    )

    fun format(formula: String): String = convert(formula.trim()).replace(Regex("\\s+"), " ").trim()

    private fun convert(source: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < source.length) {
            when (val c = source[i]) {
                '\\' -> {
                    if (i + 1 < source.length && !source[i + 1].isLetter()) {
                        out.append(source[i + 1]); i += 2
                    } else {
                        val start = i + 1
                        var end = start
                        while (end < source.length && source[end].isLetter()) end++
                        val command = source.substring(start, end)
                        i = end
                        when (command) {
                            "frac", "dfrac", "tfrac" -> {
                                val (a, nextA) = readGroup(source, i)
                                val (b, nextB) = readGroup(source, nextA)
                                i = nextB
                                val left = convert(a)
                                val right = convert(b)
                                out.append(if (left.length > 1) "($left)" else left).append("/").append(if (right.length > 1) "($right)" else right)
                            }
                            "sqrt" -> {
                                val (a, next) = readGroup(source, i)
                                i = next
                                out.append("√(").append(convert(a)).append(")")
                            }
                            "text", "mathrm", "mathbf", "operatorname" -> {
                                val (a, next) = readGroup(source, i)
                                i = next
                                out.append(a)
                            }
                            else -> out.append(symbols[command] ?: command)
                        }
                    }
                }
                '^', '_' -> {
                    val (arg, next) = readGroupOrChar(source, i + 1)
                    val map = if (c == '^') superscripts else subscripts
                    val converted = arg.map { ch -> map[ch] ?: ch }.joinToString("")
                    out.append(converted)
                    i = next
                }
                '{', '}' -> i++
                '~' -> { out.append(' '); i++ }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    private fun readGroup(source: String, start: Int): Pair<String, Int> {
        var i = start
        while (i < source.length && source[i].isWhitespace()) i++
        if (i >= source.length) return "" to i
        if (source[i] != '{') return source.substring(i, i + 1) to (i + 1)
        var depth = 1
        val begin = i + 1
        i++
        while (i < source.length && depth > 0) {
            when (source[i]) {
                '{' -> depth++
                '}' -> depth--
            }
            if (depth > 0) i++
        }
        return source.substring(begin, i.coerceAtMost(source.length)) to (i + 1).coerceAtMost(source.length)
    }

    private fun readGroupOrChar(source: String, start: Int): Pair<String, Int> = readGroup(source, start)
}
