package com.mio.tools

private data class OfficePack(val name: String, val purpose: String, val archive: String, val guide: String)

internal fun builtInOfficeSkills(): List<Entry> = listOf(
    OfficePack("officecli", "制作和修改 Word、Excel、PowerPoint，优先使用原生可编辑对象", "officecli", "officecli"),
    OfficePack("ppt-master", "按模板设计演示文稿、图表和原生元素动画", "ppt-master", "ppt-master"),
    OfficePack("office-review", "检查文档、公式、版式和交付质量", "docx", "docx、xlsx、pptx 或 pdf"),
).map { pack ->
    val base = "/opt/deskone/office"
    val dir = "/root/.deskone/skills/165/${pack.name}"
    Entry(Kind.SKILL, pack.name, """${pack.purpose}。先按需准备本地技能并读对应的 ${pack.guide}/SKILL.md。
        |mkdir -p $dir && tar -xzf $base/${pack.archive}.tgz -C $dir
        |技能根目录 $dir，OfficeCLI 已随包提供，使用 $base/officecli，必要时将 $base 加入 PATH。
        |若已安装 Office 验证工具链，可用 /opt/mio-office/bin/chromium --screenshot 检查导出的本地 HTML 排版，区分浏览器预览与原生放映验证。
        |只加载相关指南。先检查依赖，缺失时说明；不要自动下载、上传文件或运行宏。保留原件并验证输出。
    """.trimMargin(), "*", category = "Office", source = "Mio 内置", id = "deskone-${pack.name}")
}

private val officeRequest = Regex("""(?i)word\b|excel\b|powerpoint|ppt[xm]?|docx|xlsx|pdf\b|幻灯片|演示文稿|工作簿|电子表格|表格|文档排版|办公文档""")
internal fun Library.officeHint(text: String, thread: com.mio.core.model.ChatThread): String {
    if (!officeRequest.containsMatchIn(text)) return ""
    val active = items.value.filter { it.active && it.applies(thread) && it.kind == Kind.SKILL && it.id.startsWith("deskone-") }
    val preferred = when {
        Regex("美化|设计|动画|模板|风格").containsMatchIn(text) && Regex("(?i)ppt|幻灯片|演示文稿").containsMatchIn(text) -> "ppt-master"
        Regex("(?i)检查|审查|核验|pdf").containsMatchIn(text) -> "office-review"
        else -> "officecli"
    }
    return active.firstOrNull { it.id == "deskone-$preferred" }?.body.orEmpty()
}
