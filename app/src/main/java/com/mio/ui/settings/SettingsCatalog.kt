package com.mio.ui.settings

import com.mio.motion.SettingsPageRef
import com.mio.state.SettingsSection
import java.util.Locale

/**
 * 设置页路由：section 为 null 表示手机单栏的“设置首页”（分类列表），
 * detail 为二级页稳定 key（null 表示主分类主页）。
 */
internal data class SettingsRoute(
    val section: SettingsSection? = null,
    val detail: String? = null,
) {
    fun toRef(): SettingsPageRef = SettingsPageRef(section?.ordinal ?: -1, detail)
}

/** 设置搜索结果：点击后跳到对应分类/二级页；expandsLogs 表示展开运行环境里的技术日志。 */
internal data class SettingsSearchEntry(
    val id: String,
    val section: SettingsSection,
    val title: String,
    val description: String,
    val detail: String? = null,
    val expandsLogs: Boolean = false,
    val keywords: List<String> = emptyList(),
)

internal object SettingsLayout {
    /** 平板双栏阈值，按未缩放的窗口宽度判定。 */
    const val WideMinWidthDp: Float = 700f

    fun isWide(realWidthDp: Float): Boolean = realWidthDp >= WideMinWidthDp
}

/** 已合并的旧分类仍可作为跳转目标，统一落到现在的分组。 */
internal fun SettingsSection.merged(): SettingsSection = when (this) {
    SettingsSection.MODELS -> SettingsSection.AGENTS
    SettingsSection.PERSONALIZATION -> SettingsSection.CHAT
    SettingsSection.EXTENSIONS, SettingsSection.FILES, SettingsSection.DEVICES -> SettingsSection.WORKSPACES
    SettingsSection.STORAGE -> SettingsSection.RUNTIME
    else -> this
}

/** 分类说明（手机首页与搜索结果共用）。 */
internal fun settingsSectionDescription(section: SettingsSection): String = when (section) {
    SettingsSection.INTERACTION -> "启动、通知与键盘"
    SettingsSection.WORKSPACES -> "目录、文件树、Office、终端与设备、MCP 与技能"
    SettingsSection.DEVICES -> "USB 设备、终端字号、历史行数、串口和默认波特率"
    SettingsSection.STORAGE -> "缓存、任务产物、备份与恢复"
    SettingsSection.GENERAL -> "常用设置"
    SettingsSection.APPEARANCE -> "主题、字号、界面大小与动画"
    SettingsSection.PERMISSIONS -> "默认策略、当前授权与已信任设备"
    SettingsSection.MODELS -> "服务商、API 密钥与模型列表"
    SettingsSection.AGENTS -> "服务商、模型、账号、版本与子代理"
    SettingsSection.PERSONALIZATION -> "提示词、规则、工作流与项目记忆"
    SettingsSection.CHAT -> "消息显示、排队、提示词与项目记忆"
    SettingsSection.EXTENSIONS -> "MCP、技能和自定义命令"
    SettingsSection.FILES -> "读取范围与全局文件白名单"
    SettingsSection.RUNTIME -> "主机、工具链、缓存、备份与诊断"
    SettingsSection.ABOUT -> "版本、诊断入口与开源许可"
}

/**
 * 设置分类、搜索索引与路由规则的纯逻辑。
 * 分类是否展示由是否有功能项决定：暂无任何功能项的“通用”不显示；
 * 以后往 [entries] 增加通用项即可自动出现，无需改导航代码。
 */
internal const val SubagentDetail = "subagents"

internal object SettingsCatalog {
    val entries: List<SettingsSearchEntry> = listOf(
        SettingsSearchEntry("layout-memory", SettingsSection.INTERACTION, "窗口布局", "按项目记住、恢复与重置", keywords = listOf("布局", "分屏", "浮窗", "重置")),
        SettingsSearchEntry("permissions", SettingsSection.PERMISSIONS, "默认策略", "每次询问或从不询问",
            keywords = listOf("权限", "授权", "审批", "自动允许", "permission", "浏览器", "MCP")),
        SettingsSearchEntry("permission-grants", SettingsSection.PERMISSIONS, "当前会话授权", "查看与撤销", keywords = listOf("权限", "授权")),
        SettingsSearchEntry("trusted-devices", SettingsSection.PERMISSIONS, "已信任设备", "USB、串口与蓝牙信任", keywords = listOf("权限", "授权")),
        SettingsSearchEntry("startup", SettingsSection.INTERACTION, "启动", "恢复上次会话、窗口布局"),
        SettingsSearchEntry("stats", SettingsSection.CHAT, "回复信息", "回复耗时、Token 用量"),
        SettingsSearchEntry("conversation", SettingsSection.CHAT, "消息显示", "思考过程、工具调用、截图、合并、自动换行、自动跟随回复、排队、引导"),
        SettingsSearchEntry("reading", SettingsSection.APPEARANCE, "阅读与动效", "正文字号、行距、动画速度、毛玻璃强度"),
        SettingsSearchEntry("notifications", SettingsSection.INTERACTION, "通知", "任务完成、失败、审批、提问和系统通知权限"),
        SettingsSearchEntry("servers", SettingsSection.WORKSPACES, "MCP 服务器", "工具与扩展、审批", detail = "servers"),
        SettingsSearchEntry("skills", SettingsSection.WORKSPACES, "技能", "Skills", detail = "skills"),
        SettingsSearchEntry("commands", SettingsSection.WORKSPACES, "自定义命令", "指令", detail = "commands"),
        SettingsSearchEntry("context", SettingsSection.CHAT, "当前会话上下文", "Token", detail = "context"),
        SettingsSearchEntry("memory", SettingsSection.CHAT, "项目记忆", "长期记忆", detail = "memory"),
        SettingsSearchEntry("library", SettingsSection.CHAT, "提示词、规则与工作流", "模板", detail = "library"),
        SettingsSearchEntry("backup", SettingsSection.RUNTIME, "备份与恢复", "导入与导出", detail = "backup"),
        SettingsSearchEntry("output", SettingsSection.RUNTIME, "任务产物", "归档文件", detail = "output"),
        SettingsSearchEntry("tree", SettingsSection.WORKSPACES, "文件树", "隐藏文件、合并目录、构建目录"),
        SettingsSearchEntry(id = "interaction", section = SettingsSection.INTERACTION, title = "回车批准权限", description = "键盘、快捷键、Enter"),
        SettingsSearchEntry(id = "workspaces", section = SettingsSection.WORKSPACES, title = "管理工作区", detail = "manage", description = "直连目录、同步和工作副本"),
        SettingsSearchEntry(id = "devices", section = SettingsSection.WORKSPACES, title = "终端与设备", description = "终端字号、历史行数、串口和默认波特率"),
        SettingsSearchEntry(id = "storage", section = SettingsSection.RUNTIME, title = "清理会话缓存", description = "释放内存、自动清理、浏览器截图缓存"),
        SettingsSearchEntry(id = "office-engine", section = SettingsSection.WORKSPACES,
            title = "默认使用 Collabora", description = "在 Office 面板中打开文档、表格和演示文稿",
            keywords = listOf("Word", "Excel", "PPT", "表格", "放映", "排版")),
        SettingsSearchEntry(
            id = "theme",
            section = SettingsSection.APPEARANCE,
            title = "主题",
            description = "跟随系统、浅色或深色，点击立即生效并显示预览",
            keywords = listOf("外观", "深色", "浅色", "夜间", "跟随系统", "theme", "dark", "light"),
        ),
        SettingsSearchEntry(
            id = "ui-scale",
            section = SettingsSection.APPEARANCE,
            title = "界面大小",
            description = "80%–130% 调整全部文字、控件与间距，立即生效并保存",
            keywords = listOf("外观", "缩放", "字号", "字体", "大小", "scale", "font", "size"),
        ),
        SettingsSearchEntry(
            id = "frame-rate",
            section = SettingsSection.APPEARANCE,
            title = "界面动画帧率",
            description = "减少动态效果，调整界面动画帧率",
            keywords = listOf("外观", "动效", "减少动画", "减少动态效果", "刷新率", "高刷", "帧率", "fps", "frame", "refresh"),
        ),
        SettingsSearchEntry(
            id = "providers",
            section = SettingsSection.AGENTS,
            title = "服务商管理",
            description = "添加、编辑或删除模型服务商，配置 API 密钥与模型",
            keywords = listOf("模型服务", "api key", "密钥", "渠道", "provider", "model"),
        ),
        SettingsSearchEntry(
            id = "provider-add",
            section = SettingsSection.AGENTS,
            title = "添加服务商",
            description = "新建模型服务商并绑定到 Agent",
            detail = ProviderDetailNew,
            keywords = listOf("新建", "模型服务", "provider", "add"),
        ),
        SettingsSearchEntry(
            id = SubagentDetail,
            section = SettingsSection.AGENTS,
            title = "子代理",
            description = "默认模型、思考强度、并发、权限与嵌套",
            keywords = listOf("子代理", "subagent", "并发", "权限", "嵌套", "思考强度"),
            detail = SubagentDetail,
        ),
        SettingsSearchEntry(
            id = "agents",
            section = SettingsSection.AGENTS,
            title = "Agent 后端",
            description = "选择默认 Agent，管理安装、模型来源与官方账号登录",
            keywords = listOf("claude", "codex", "dsh", "antigravity", "登录", "安装", "backend", "agent"),
        ),
        SettingsSearchEntry(
            id = "prompt-injection",
            section = SettingsSection.CHAT,
            title = "提示词注入",
            description = "提示词、规则、工作流与项目记忆",
            keywords = listOf("个性化", "系统提示词", "前缀", "personalization", "prompt", "injection"),
        ),
        SettingsSearchEntry(
            id = "file-access",
            section = SettingsSection.WORKSPACES, detail = "access",
            title = "文件读取范围",
            description = "仅读取工作区、仅读取选择文件或全盘读取",
            keywords = listOf("权限", "白名单", "文件", "permission", "whitelist", "storage", "file"),
        ),
        SettingsSearchEntry(
            id = "runtime-host",
            section = SettingsSection.RUNTIME,
            title = "Agent 主机",
            description = "查看运行状态、版本与连接，安装、停止或重置运行时",
            keywords = listOf("运行环境", "运行时", "引擎", "engine", "runtime", "host"),
        ),
        SettingsSearchEntry(
            id = "toolchains",
            section = SettingsSection.RUNTIME,
            title = "按需工具链",
            description = "Java、Go、Rust、C/C++ 按需安装与卸载",
            keywords = listOf("运行环境", "java", "go", "rust", "c++", "gcc", "apt", "工具"),
        ),
        SettingsSearchEntry(
            id = "runtime-memory",
            section = SettingsSection.RUNTIME,
            title = "设备内存",
            description = "查看设备已用内存与 Mio 占用",
            keywords = listOf("运行环境", "内存", "memory", "ram"),
        ),
        SettingsSearchEntry(
            id = "runtime-logs",
            section = SettingsSection.RUNTIME,
            title = "技术日志",
            description = "默认折叠，展开查看 Agent 主机最近 20 行日志",
            expandsLogs = true,
            keywords = listOf("运行环境", "日志", "诊断", "log", "logs", "diagnostics"),
        ),
        SettingsSearchEntry(
            id = "about",
            section = SettingsSection.ABOUT,
            title = "关于 Mio",
            description = "版本信息、开源许可与上游仓库",
            keywords = listOf("关于", "版本", "许可", "license", "agpl", "github", "repo", "upstream"),
        ),
    )

    /** 有功能项的分类，按导航顺序排列；没有功能项的“通用”不展示。 */
    val visibleSections: List<SettingsSection> = SettingsSection.entries.filter { section ->
        entries.any { it.section == section }
    }

    fun isVisible(section: SettingsSection): Boolean = section in visibleSections

    fun firstVisible(): SettingsSection = visibleSections.firstOrNull() ?: SettingsSection.ABOUT

    fun entriesFor(section: SettingsSection): List<SettingsSearchEntry> =
        entries.filter { it.section == section }

    fun search(query: String): List<SettingsSearchEntry> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        val lowered = text.lowercase(Locale.ROOT)
        val tokens = lowered.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return entries.filter { entry ->
            val haystack = buildString {
                append(entry.title.lowercase(Locale.ROOT)).append(' ')
                append(entry.description.lowercase(Locale.ROOT)).append(' ')
                append(entry.section.label.lowercase(Locale.ROOT)).append(' ')
                entry.keywords.forEach { append(it.lowercase(Locale.ROOT)).append(' ') }
            }
            tokens.all { it in haystack }
        }.sortedBy { entry -> if (entry.title.lowercase(Locale.ROOT).contains(lowered)) 0 else 1 }
    }
}

/** 按窗口形态把路由归一化：宽屏首页落到第一个可见分类，窄屏隐藏分类回首页。 */
internal fun SettingsRoute.effectivePage(wide: Boolean): SettingsRoute {
    val current = section?.merged()
    return when {
        current == null -> if (wide) SettingsRoute(SettingsCatalog.firstVisible()) else this
        !SettingsCatalog.isVisible(current) ->
            if (wide) SettingsRoute(SettingsCatalog.firstVisible()) else SettingsRoute()
        else -> copy(section = current)
    }
}

internal fun SettingsRoute.canGoBack(wide: Boolean): Boolean =
    if (wide) detail != null else section != null

/** 返回上一级：二级页回分类主页；手机单栏分类页回设置首页；宽屏分类主页没有可退层级。 */
internal fun SettingsRoute.back(wide: Boolean): SettingsRoute? = when {
    detail != null -> copy(detail = null)
    !wide && section != null -> SettingsRoute()
    else -> null
}

internal data class InitialSettingsRoute(
    val route: SettingsRoute,
    val expandLogs: Boolean = false,
)

/** 打开设置时的初始路由：跨页深链“查看日志 / 管理服务商”优先于上次分类。 */
internal fun initialSettingsRoute(section: SettingsSection, detailRequest: String?): InitialSettingsRoute = when (detailRequest) {
    "runtime" -> InitialSettingsRoute(SettingsRoute(SettingsSection.RUNTIME), expandLogs = true)
    "providers" -> InitialSettingsRoute(SettingsRoute(SettingsSection.AGENTS))
    else -> {
        val visible = section.merged().takeIf(SettingsCatalog::isVisible)
        InitialSettingsRoute(if (visible != null) SettingsRoute(visible) else SettingsRoute())
    }
}