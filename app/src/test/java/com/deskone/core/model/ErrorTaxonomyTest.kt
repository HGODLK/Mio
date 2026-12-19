package com.deskone.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorTaxonomyTest {
    @Test fun runtimeErrorsWinOverNetworkKeywords() {
        assertEquals(ErrorCategory.RUNTIME, ErrorClassifier.classify("运行时没起来：Agent 主机尚未就绪"))
        assertEquals(ErrorCategory.RUNTIME, ErrorClassifier.classify("读取 Agent 列表失败：timeout"))
        assertEquals(ErrorCategory.RUNTIME, ErrorClassifier.classify("准备会话超时（60 秒）"))
    }

    @Test fun classifiesNetworkErrors() {
        assertEquals(ErrorCategory.NETWORK, ErrorClassifier.classify("网络连接失败：Unable to resolve host"))
        assertEquals(ErrorCategory.NETWORK, ErrorClassifier.classify("Request timed out"))
        assertEquals(ErrorCategory.NETWORK, ErrorClassifier.classify("无法连接服务商，请检查网络"))
        val guidance = ErrorClassifier.guidance("网络连接失败")
        assertEquals("网络连接失败", guidance.title)
        assertEquals(listOf(ErrorAction.QUICK_RETRY), guidance.actions)
    }

    @Test fun classifiesModelErrorsAndActions() {
        val auth = ErrorClassifier.guidance("401 Unauthorized: invalid api key")
        assertEquals(ErrorCategory.MODEL, auth.category)
        assertEquals("认证失败", auth.title)
        assertEquals(listOf(ErrorAction.OPEN_MODEL_SETTINGS), auth.actions)

        val missing = ErrorClassifier.guidance("model_not_found: unknown model gpt-x")
        assertEquals(ErrorCategory.MODEL, missing.category)
        assertEquals("当前模型不可用", missing.title)
        assertEquals(listOf(ErrorAction.OPEN_MODEL_SETTINGS), missing.actions)

        assertEquals(ErrorCategory.MODEL, ErrorClassifier.classify("打开 Agent 会话失败：后端未确认会话的模型来源"))

        val rate = ErrorClassifier.guidance("429 too many requests")
        assertEquals(ErrorCategory.MODEL, rate.category)
        assertEquals(listOf(ErrorAction.QUICK_RETRY, ErrorAction.OPEN_MODEL_SETTINGS), rate.actions)
    }

    @Test fun runtimeGuidanceOffersRestartAndLogs() {
        val guidance = ErrorClassifier.guidance("运行时没起来：Agent 主机尚未就绪")
        assertEquals(ErrorCategory.RUNTIME, guidance.category)
        assertEquals("运行时尚未就绪", guidance.title)
        assertEquals(listOf(ErrorAction.RESTART_RUNTIME, ErrorAction.OPEN_RUNTIME_LOGS), guidance.actions)
    }

    @Test fun classifiesSessionAndFallback() {
        val full = ErrorClassifier.guidance("会话名额已满，请等待运行中的任务结束")
        assertEquals(ErrorCategory.SESSION, full.category)
        assertEquals("会话名额已满", full.title)
        assertTrue(full.actions.isEmpty())

        val chinese = ErrorClassifier.guidance("没有更多信息")
        assertEquals(ErrorCategory.UNKNOWN, chinese.category)
        assertEquals("本轮未完成", chinese.title)
        assertEquals(listOf(ErrorAction.QUICK_RETRY), chinese.actions)

        val empty = ErrorClassifier.guidance("  ")
        assertEquals("请求失败", empty.title)
        assertEquals("未收到更多错误信息，请稍后重试。", empty.detail)
    }
}