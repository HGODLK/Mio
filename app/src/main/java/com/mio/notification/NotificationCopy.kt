package com.mio.notification

import com.mio.core.model.ErrorCategory

/** 系统通知的标题/正文与是否提供“快速重试”动作。 */
data class NotificationCopy(
    val title: String,
    val text: String,
    val retryAction: Boolean = false,
    val replyAction: Boolean = false,
) {
    /** 只用固定短语与错误大类，避免通知栏泄露正文、路径或工具参数。 */
    companion object {
        fun of(signal: BackgroundTaskSignal): NotificationCopy = when (signal.kind) {
            BackgroundSignalKind.COMPLETED -> NotificationCopy(
                title = "对话已完成",
                text = "后台对话已结束，点击查看结果",
                replyAction = true,
            )
            BackgroundSignalKind.FAILED -> NotificationCopy(
                title = "对话未完成",
                text = if (signal.quickRetryAvailable) {
                    "后台对话遇到${categoryLabel(signal.errorCategory)}问题，点击查看并重试"
                } else {
                    "后台对话遇到${categoryLabel(signal.errorCategory)}问题，点击查看"
                },
                retryAction = signal.quickRetryAvailable,
            )
            BackgroundSignalKind.APPROVAL -> NotificationCopy(
                title = "等待授权",
                text = "有操作在等待你的确认，点击处理",
            )
            BackgroundSignalKind.QUESTION -> NotificationCopy(
                title = "等待回答",
                text = "有问题需要你回答，点击处理",
            )
        }

        private fun categoryLabel(category: ErrorCategory?): String = when (category) {
            ErrorCategory.NETWORK -> "网络"
            ErrorCategory.MODEL -> "模型"
            ErrorCategory.RUNTIME -> "运行时"
            ErrorCategory.SESSION -> "会话"
            ErrorCategory.UNKNOWN, null -> "未知"
        }
    }
}
