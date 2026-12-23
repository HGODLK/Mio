package com.mio.state.permission

import com.mio.dsh.ApprovalRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoApprovalTest {
    private val center = PermissionCenter(object : PermissionCenter.Store {
        private val values = HashMap<String, String?>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String?) { values[key] = value }
    })
    private val pending = mutableMapOf<String, List<ApprovalRequest>>()
    private val sent = mutableListOf<Pair<String, String>>()

    private fun gate(id: String, tool: String = "Bash") = ApprovalRequest(id, "s", tool, null, null)

    @Test
    fun `默认等待用户且会话授权只作用于本会话`() = runTest {
        val auto = AutoApproval(center, backgroundScope, { pending }, { "项目" }) { thread, id -> sent += thread to id }
        pending["甲"] = listOf(gate("1")); pending["乙"] = listOf(gate("2"))
        auto.check("甲"); auto.check("乙")
        assertTrue(sent.isEmpty())
        auto.allowSession("1"); runCurrent()
        assertEquals(listOf("甲" to "1"), sent)
    }

    @Test
    fun `计划确认和提问不代答且同一请求只应答一次`() = runTest {
        val auto = AutoApproval(center, backgroundScope, { pending }, { "项目" }) { thread, id -> sent += thread to id }
        runCurrent()
        pending["甲"] = listOf(gate("1", "ExitPlanMode"), gate("2", "AskUserQuestion"), gate("3"))
        center.setGlobal(PermissionChoice.ALWAYS); runCurrent()
        auto.check("甲"); auto.check("甲")
        assertEquals(listOf("甲" to "3"), sent)
        assertFalse(auto.offersSession("1"))
        assertTrue(auto.offersSession("3"))
    }
}
