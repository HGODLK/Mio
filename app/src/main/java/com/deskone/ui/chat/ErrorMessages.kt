package com.deskone.ui.chat

/** 把常见的原始错误收成可读中文；原文仍保留在可展开详情里。 */
object ErrorMessages {
    data class Friendly(val title: String, val detail: String)

    fun explain(raw: String): Friendly {
        val value = raw.trim()
        val lower = value.lowercase()
        return when {
            value.contains("会话名额已满") || "too-many-sessions" in lower || "too many sessions" in lower ->
                Friendly("会话名额已满", "请等待其他运行中的任务结束，或停止不用的会话后重试。")
            value.contains("运行时没起来") || "agent host" in lower && ("not ready" in lower || "尚未就绪" in value) ->
                Friendly("运行时尚未就绪", value.ifBlank { "Agent 主机还没有启动完成，请稍后重试。" })
            "401" in lower || "unauthorized" in lower || "authentication" in lower || "invalid api key" in lower || "认证失败" in value || "密钥" in value ->
                Friendly("认证失败", "请检查服务商 API 密钥或账号登录状态，必要时重新登录。")
            "timeout" in lower || "timed out" in lower || "network" in lower || "unable to resolve" in lower ||
                "failed to connect" in lower || "connection reset" in lower || "网络" in value || "超时" in value ->
                Friendly("网络连接失败", "请检查当前网络或服务商地址是否可访问，然后重试。")
            "model_not_found" in lower || "model not found" in lower || "unknown model" in lower || "unsupported model" in lower || "模型不支持" in value ->
                Friendly("当前模型不可用", "请到模型选择器切换模型，或检查服务商配置中的模型 ID。")
            "会话已结束" in value || "已关闭" in value ->
                Friendly("会话已结束", value)
            value.isNotBlank() && value.any { it.code in 0x4e00..0x9fff } ->
                Friendly("本轮未完成", value)
            else -> Friendly("请求失败", value.ifBlank { "未收到更多错误信息，请稍后重试。" })
        }
    }
}
