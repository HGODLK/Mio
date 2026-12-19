package com.deskone.core.model

/**
 * 错误大类：聊天错误卡、后台通知与处理入口共用同一套分类。
 * 网络 / 模型 / 运行时是主要三类，会话与其他作为兜底，避免把未知错误硬塞进不匹配的分类。
 */
enum class ErrorCategory(val label: String) {
    NETWORK("网络"),
    MODEL("模型"),
    RUNTIME("运行时"),
    SESSION("会话"),
    UNKNOWN("其他"),
}

/**
 * 错误卡可提供的显式处理入口。
 * 所有重试都必须由用户点击触发，不自动重发，也不替用户改写模型或运行时配置。
 */
enum class ErrorAction {
    /** 重试最近一条失败/未知的用户消息。 */
    QUICK_RETRY,
    /** 打开设置里的“模型与 Agent”，检查服务商、密钥或模型配置。 */
    OPEN_MODEL_SETTINGS,
    /** 重新启动本机 Agent 主机运行时。 */
    RESTART_RUNTIME,
    /** 打开设置里的运行时日志。 */
    OPEN_RUNTIME_LOGS,
}

/** 一条错误对应的可读标题、说明与处理入口。 */
data class ErrorGuidance(
    val category: ErrorCategory,
    val title: String,
    val detail: String,
    val actions: List<ErrorAction> = emptyList(),
)

/**
 * 纯字符串分类器：Agent 后端、主机与运行时返回的错误原文形态不一，这里只按稳定关键字归类，
 * 不改写原始错误（原始内容仍由调用方保留在可展开详情里）。
 */
object ErrorClassifier {
    private val runtimeMarkers = listOf(
        "运行时没起来", "运行时尚未就绪", "运行时未就绪", "运行环境", "无法读取运行时状态",
        "运行时状态", "运行时升级", "runtime_upgrade", "agent 主机", "agent host", "agent-host",
        "host.json", "连接 agent 主机失败", "读取 agent 列表失败", "准备会话超时", "恢复会话超时",
        "agent 通道", "agent channel", "websocket failed", "websocket upgrade refused",
        "http request failed", "proot", "rootfs", "tawcroot", "解包", "安装失败",
        "no space left on device", "enospc", "磁盘空间不足",
    )
    private val authMarkers = listOf(
        "unauthorized", "authentication", "invalid api key", "incorrect api key", "api key",
        "invalid_api_key", "认证失败", "密钥", "凭据", "credential", "auth missing", "auth_required",
        "not logged in", "未登录", "登录状态", "请先登录",
    )
    private val rateLimitMarkers = listOf(
        "rate limit", "rate_limit", "rate_limit_exceeded", "too many requests", "quota",
        "insufficient_quota", "余额不足", "insufficient balance", "overloaded", "过载",
    )
    /** 强模型标记：自身已明确指向模型/服务商配置，优先于网络关键词判断。 */
    private val strongModelMarkers = listOf(
        "model_not_found", "model not found", "unknown model", "unsupported model",
        "模型不支持", "模型不可用", "当前模型", "模型来源", "模型 ID", "模型 id", "具体模型",
        "所选模型", "目标模型", "不属于所选服务商渠道", "未确认所选模型来源",
        "未确认会话的模型来源", "未确认该会话的模型来源", "模型来源校验失败",
        "context_length_exceeded", "max_tokens", "provider error", "invalid_request_error",
    )
    /** 弱模型标记：放在网络判断之后，避免“无法连接服务商”被误判为模型问题。 */
    private val weakModelMarkers = listOf("模型配置", "模型名称", "模型不存在", "服务商配置", "服务商返回", "服务商拒绝")
    private val networkMarkers = listOf(
        "网络连接失败", "网络", "超时", "无法连接", "连接失败", "连接被拒绝", "连接重置", "断网",
        "timeout", "timed out", "time out", "network", "unable to resolve", "unknownhost",
        "failed to connect", "connection reset", "connection refused", "connection closed",
        "connection error", "socket", "fetch failed", "econnrefused", "econnreset", "enotfound",
        "etimedout", "socket hang up", "unreachable", "offline", "dns", "bad gateway",
        "service unavailable", "gateway timeout",
    )
    private val sessionMarkers = listOf(
        "会话名额已满", "too-many-sessions", "too many sessions",
        "会话已结束", "会话已关闭", "会话关闭", "会话不存在", "对话不存在",
        "当前会话未开放", "会话尚未连接", "会话未连接", "会话仍在初始化",
        "会话已切换", "对话已切换", "不支持原生", "无法原生分叉", "无法原地",
    )
    private val status401 = Regex("\\b401\\b")
    private val status429 = Regex("\\b429\\b")

    fun classify(raw: String): ErrorCategory {
        val value = raw.trim()
        if (value.isEmpty()) return ErrorCategory.UNKNOWN
        val lower = value.lowercase()
        if (isRuntime(value, lower)) return ErrorCategory.RUNTIME
        if (isStrongModel(value, lower)) return ErrorCategory.MODEL
        if (isNetwork(lower)) return ErrorCategory.NETWORK
        if (isSession(lower)) return ErrorCategory.SESSION
        if (isWeakModel(value, lower)) return ErrorCategory.MODEL
        return ErrorCategory.UNKNOWN
    }

    fun guidance(raw: String): ErrorGuidance {
        val value = raw.trim()
        val category = classify(value)
        val lower = value.lowercase()
        return when (category) {
            ErrorCategory.RUNTIME -> {
                val notReady = listOf("没起来", "未就绪", "尚未就绪", "not ready", "还没启动", "启动完成").any { it in value || it in lower }
                ErrorGuidance(
                    category = ErrorCategory.RUNTIME,
                    title = if (notReady) "运行时尚未就绪" else "运行时异常",
                    detail = if (notReady) "Agent 主机还没有启动完成，请重启运行时或查看日志后重试。"
                    else "运行时出现异常，请重启运行时或查看日志。",
                    actions = listOf(ErrorAction.RESTART_RUNTIME, ErrorAction.OPEN_RUNTIME_LOGS),
                )
            }
            ErrorCategory.MODEL -> when {
                isAuth(lower) -> ErrorGuidance(
                    category = ErrorCategory.MODEL,
                    title = "认证失败",
                    detail = "请检查服务商 API 密钥或账号登录状态，必要时重新登录。",
                    actions = listOf(ErrorAction.OPEN_MODEL_SETTINGS),
                )
                isRateLimited(lower) -> ErrorGuidance(
                    category = ErrorCategory.MODEL,
                    title = "模型服务受限",
                    detail = "服务商限流或额度不足，请稍后重试或检查服务商配置。",
                    actions = listOf(ErrorAction.QUICK_RETRY, ErrorAction.OPEN_MODEL_SETTINGS),
                )
                isModelUnavailable(lower) -> ErrorGuidance(
                    category = ErrorCategory.MODEL,
                    title = "当前模型不可用",
                    detail = "请到模型选择器切换模型，或检查服务商配置中的模型 ID。",
                    actions = listOf(ErrorAction.OPEN_MODEL_SETTINGS),
                )
                else -> ErrorGuidance(
                    category = ErrorCategory.MODEL,
                    title = "模型配置异常",
                    detail = "请检查模型与服务商配置，必要时切换模型后重试。",
                    actions = listOf(ErrorAction.OPEN_MODEL_SETTINGS),
                )
            }
            ErrorCategory.NETWORK -> ErrorGuidance(
                category = ErrorCategory.NETWORK,
                title = "网络连接失败",
                detail = "请检查当前网络或服务商地址是否可访问，然后重试。",
                actions = listOf(ErrorAction.QUICK_RETRY),
            )
            ErrorCategory.SESSION -> when {
                value.contains("会话名额已满") || "too-many-sessions" in lower || "too many sessions" in lower -> ErrorGuidance(
                    category = ErrorCategory.SESSION,
                    title = "会话名额已满",
                    detail = "请等待其他运行中的任务结束，或停止不用的会话后重试。",
                )
                value.contains("会话已结束") || value.contains("已关闭") -> ErrorGuidance(
                    category = ErrorCategory.SESSION,
                    title = "会话已结束",
                    detail = value.ifBlank { "请新建对话继续。" },
                )
                else -> ErrorGuidance(
                    category = ErrorCategory.SESSION,
                    title = "会话暂不可用",
                    detail = value.ifBlank { "请稍后重试或新建对话。" },
                )
            }
            ErrorCategory.UNKNOWN -> {
                val chinese = value.any { it.code in 0x4e00..0x9fff }
                ErrorGuidance(
                    category = ErrorCategory.UNKNOWN,
                    title = if (chinese) "本轮未完成" else "请求失败",
                    detail = value.ifBlank { "未收到更多错误信息，请稍后重试。" },
                    actions = listOf(ErrorAction.QUICK_RETRY),
                )
            }
        }
    }

    private fun isRuntime(value: String, lower: String): Boolean =
        runtimeMarkers.any { it in lower || it in value }

    private fun isAuth(lower: String): Boolean =
        status401.containsMatchIn(lower) || authMarkers.any { it in lower }

    private fun isRateLimited(lower: String): Boolean =
        status429.containsMatchIn(lower) || rateLimitMarkers.any { it in lower }

    private fun isModelUnavailable(lower: String): Boolean =
        listOf(
            "model_not_found", "model not found", "unknown model", "unsupported model",
            "模型不支持", "模型不可用", "当前模型",
        ).any { it in lower }

    private fun isStrongModel(value: String, lower: String): Boolean {
        if (isAuth(lower) || isRateLimited(lower) || isModelUnavailable(lower)) return true
        return strongModelMarkers.any { it in lower || it in value }
    }

    private fun isWeakModel(value: String, lower: String): Boolean =
        weakModelMarkers.any { it in lower || it in value }

    private fun isNetwork(lower: String): Boolean = networkMarkers.any { it in lower }

    private fun isSession(lower: String): Boolean = sessionMarkers.any { it in lower }
}