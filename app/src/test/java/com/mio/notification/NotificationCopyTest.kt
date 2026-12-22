package com.mio.notification

import com.mio.core.model.ErrorCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCopyTest {
    @Test fun failureCopyUsesOnlyCategoryNotPrivateContent() {
        val copy = NotificationCopy.of(
            BackgroundTaskSignal(
                threadId = "thread-secret-123",
                kind = BackgroundSignalKind.FAILED,
                errorCategory = ErrorCategory.RUNTIME,
                quickRetryAvailable = true,
            ),
        )
        assertTrue(copy.title.contains("未完成"))
        assertTrue(copy.text.contains("运行时"))
        assertTrue(copy.retryAction)
        assertFalse(copy.title.contains("secret"))
        assertFalse(copy.text.contains("secret"))
    }

    @Test fun failureWithoutRetryOfferDoesNotPromiseRetry() {
        val copy = NotificationCopy.of(
            BackgroundTaskSignal(
                threadId = "thread-2",
                kind = BackgroundSignalKind.FAILED,
                errorCategory = ErrorCategory.MODEL,
                quickRetryAvailable = false,
            ),
        )
        assertTrue(copy.text.contains("模型"))
        assertFalse(copy.text.contains("重试"))
        assertFalse(copy.retryAction)
    }

    @Test fun authAndCompletionCopyAreGeneric() {
        val approval = NotificationCopy.of(BackgroundTaskSignal("thread-1", BackgroundSignalKind.APPROVAL))
        assertTrue(approval.title.contains("授权"))
        assertFalse(approval.retryAction)
        val question = NotificationCopy.of(BackgroundTaskSignal("thread-1", BackgroundSignalKind.QUESTION))
        assertTrue(question.title.contains("回答"))
        val done = NotificationCopy.of(BackgroundTaskSignal("thread-1", BackgroundSignalKind.COMPLETED))
        assertTrue(done.title.contains("完成"))
        assertFalse(done.text.contains("thread-1"))
        assertTrue(done.replyAction)
        assertFalse(approval.replyAction)
    }
}