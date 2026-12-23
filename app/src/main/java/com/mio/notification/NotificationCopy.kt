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

        /** 快捷回复的进度；为空表示没有受理。 */
        internal fun reply(state: com.mio.state.Delivery?): NotificationCopy = when (state) {
            com.mio.state.Delivery.QUEUED -> NotificationCopy("回复已排队", "当前回合结束后发送，点击查看")
            com.mio.state.Delivery.SENDING -> NotificationCopy("回复发送中", "等待 Agent 确认")
            com.mio.state.Delivery.SENT -> NotificationCopy("回复已发送", "Agent 正在继续处理")
            com.mio.state.Delivery.FAILED -> NotificationCopy("回复发送失败", "内容已保留在会话中，点击编辑后重发")
            com.mio.state.Delivery.UNKNOWN -> NotificationCopy("回复状态待确认", "点击打开会话核对，不会自动重发")
            null -> NotificationCopy("回复未发送", "内容已保存为草稿，点击打开会话后重发")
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
