package com.mio.state

import com.mio.core.model.AgentBackend

/*
 * 逐轮前置提示词注入：只把注入文本发给后端，界面对话历史保持用户输入的原话。
 * 用固定标记 + 字符长度封装注入块；主机回显/历史回放时按长度剥掉，不依赖当前设置（用户之后改提示词也能正确剥离旧消息）。
 */

private const val InjectionMarker = "参考上下文（字符数）："
private const val LegacyMarker = "<!-- deskone:prompt-injection:v1 -->"
/** 常见顶级目录名；"/sdcard 里的照片整理一下" 这类以目录开头的普通提问不能当斜杠命令而跳过注入。 */
private val TopLevelDirectoryNames = setOf(
    "sdcard", "storage", "tmp", "root", "home", "etc", "var", "usr", "proc", "sys", "dev", "data",
    "mnt", "opt", "system", "apex", "bin", "sbin", "lib", "run", "boot", "media",
)

/** 把 [prompt]（去掉首尾空白后非空）放在 [text] 前发送；关闭或空白时原样返回。 */
internal fun applyPerTurnInjection(text: String, prompt: String): String {
    val trimmed = prompt.trim()
    if (trimmed.isEmpty()) return text
    return "$InjectionMarker${trimmed.length}\n$trimmed\n$text"
}

/** 剥离消息开头的逐轮注入块；不是注入格式的普通文本（包括用户自己写的同款标记但长度不对）原样返回。 */
internal fun stripPerTurnInjection(text: String): String {
    val lengthStart = when {
        text.startsWith(InjectionMarker) -> InjectionMarker.length
        text.startsWith(LegacyMarker) -> LegacyMarker.length
        else -> return text
    }
    val lineEnd = text.indexOf('\n', lengthStart)
    if (lineEnd <= lengthStart) return text
    val declared = text.substring(lengthStart, lineEnd).toIntOrNull() ?: return text
    if (declared < 0 || declared >= text.length - lineEnd) return text
    val promptStart = lineEnd + 1
    val promptEnd = promptStart + declared
    if (promptEnd >= text.length || text[promptEnd] != '\n') return text
    return text.substring(promptEnd + 1)
}

/**
 * 斜杠命令与 `!` 命令必须裸发送：Codex/Claude 在路由命令时按原始文本匹配（/review、/compact、!bash 等），
 * 前置注入块会让它们匹配失败并掉进普通模型输入，所以命令消息不附加逐轮提示词。
 */
internal fun isNativeCommandText(text: String, backend: AgentBackend? = null): Boolean {
    val trimmed = text.trim()
    // 斜杠只认“/命令名 + 可选参数”的形状（与 Codex 路由一致）；/sdcard/a.pdf、/root/x.log 这类绝对路径仍正常注入。
    val slash = Regex("""^/([A-Za-z0-9_-]+)(?:\s+[\s\S]*)?$""").matchEntire(trimmed)
    if (slash != null && slash.groupValues[1].lowercase() !in TopLevelDirectoryNames) return true
    // Claude 的 bash 模式：! 后直接跟命令（!ls、!git status）或空格均可，!= 明显不是命令；
    // 其它后端不认这种无空白形式，只保守识别“! + 空白 + 命令”。
    if (backend == AgentBackend.CLAUDE_CODE) return trimmed.startsWith("!") && !trimmed.startsWith("!=")
    return Regex("""^!\s+\S[\s\S]*$""").matches(trimmed)
}
