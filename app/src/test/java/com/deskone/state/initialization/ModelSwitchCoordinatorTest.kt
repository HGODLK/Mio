package com.deskone.state.initialization

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSwitchCoordinatorTest {
    @Test fun 快速连续选择只让最后一次更新界面() = runTest {
        val coordinator = ModelSwitchCoordinator()
        val gate = CompletableDeferred<Unit>()
        val applied = mutableListOf<String>()
        val first = async {
            coordinator.switchModel("t1", "model-a") {
                gate.await()
                applied += "model-a"
                Result.success("model-a")
            }
        }
        runCurrent()
        assertTrue(coordinator.state.value.switching)
        assertEquals("model-a", coordinator.state.value.targetModelId)
        val second = async {
            coordinator.switchModel("t1", "model-b") {
                applied += "model-b"
                Result.success("model-b")
            }
        }
        runCurrent()
        assertEquals("model-b", coordinator.state.value.targetModelId)
        gate.complete(Unit)
        assertNull(first.await()) // 旧请求被新序号取代，不再更新 UI
        assertEquals("model-b", second.await()?.getOrNull())
        assertEquals(listOf("model-a", "model-b"), applied) // 后端调用串行且按选择顺序完成
        val state = coordinator.state.value
        assertFalse(state.switching)
        assertEquals("model-b", state.targetModelId)
        assertNull(state.error)
    }

    @Test fun 切换失败发布错误并结束加载() = runTest {
        val coordinator = ModelSwitchCoordinator()
        val result = coordinator.switchModel("t1", "bad-model") { Result.failure(IllegalStateException("后端拒绝")) }
        assertTrue(result!!.isFailure)
        val state = coordinator.state.value
        assertFalse(state.switching)
        assertNotNull(state.error)
        assertTrue(state.error!!.contains("后端拒绝"))
        assertEquals("t1", state.threadId)
    }

    @Test fun 不同线程互不串状态且异常被收口() = runTest {
        val coordinator = ModelSwitchCoordinator()
        val failed = coordinator.switchModel("t1", "x") { throw IllegalStateException("连接断开") }
        assertTrue(failed!!.isFailure)
        assertEquals("t1", coordinator.state.value.threadId)
        assertTrue(coordinator.state.value.error!!.contains("连接断开"))
        coordinator.clearError()
        assertNull(coordinator.state.value.threadId)
        val ok = coordinator.switchModel("t2", "y") { Result.success("y") }
        assertEquals("y", ok!!.getOrNull())
        assertEquals("t2", coordinator.state.value.threadId)
        assertFalse(coordinator.isSwitching("t1"))
    }
}
