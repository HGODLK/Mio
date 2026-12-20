package com.mio.data.browser

import com.mio.core.model.ToolCallState
import com.mio.core.model.ToolCallStatus

private fun ToolCallState.isScreenshot() =
    name.contains("screenshot", true) || argumentsJson.contains("screenshot", true) &&
        (name.contains("browser", true) || name.contains("mcp", true) || name == "tool")

internal fun runningCaptureOwner(tools: List<ToolCallState>) =
    tools.singleOrNull { it.status == ToolCallStatus.RUNNING && it.isScreenshot() }?.id

// 消息事件晚于浏览器请求时只接受唯一覆盖采集时刻的截图调用。
internal fun BrowserCapture.owner(tools: List<ToolCallState>) = toolId ?: tools.singleOrNull {
    it.startedAtMs in 1..createdAt && (it.endedAtMs >= createdAt ||
        it.endedAtMs == 0L && it.status == ToolCallStatus.RUNNING) && it.isScreenshot()
}?.id
