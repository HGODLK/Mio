package com.deskone.ui.chat

import com.deskone.core.model.ErrorAction
import com.deskone.core.model.ErrorCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorMessagesTest {
    @Test fun delegatesCategoryAndActionsToClassifier() {
        val runtime = ErrorMessages.explain("运行时没起来：Agent 主机尚未就绪")
        assertEquals(ErrorCategory.RUNTIME, runtime.category)
        assertEquals("运行时尚未就绪", runtime.title)
        assertEquals(listOf(ErrorAction.RESTART_RUNTIME, ErrorAction.OPEN_RUNTIME_LOGS), runtime.actions)

        val session = ErrorMessages.explain("会话名额已满")
        assertEquals("会话名额已满", session.title)
        assertEquals(ErrorCategory.SESSION, session.category)

        val network = ErrorMessages.explain("timeout")
        assertEquals("网络连接失败", network.title)
        assertTrue(ErrorAction.QUICK_RETRY in network.actions)
    }

    @Test fun keepsLegacyFallbackCopy() {
        val chinese = ErrorMessages.explain("原始中文错误")
        assertEquals("本轮未完成", chinese.title)
        assertEquals("原始中文错误", chinese.detail)
        val blank = ErrorMessages.explain("")
        assertEquals("请求失败", blank.title)
        assertEquals("未收到更多错误信息，请稍后重试。", blank.detail)
    }
}