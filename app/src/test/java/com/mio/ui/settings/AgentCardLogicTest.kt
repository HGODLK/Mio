package com.mio.ui.settings

import com.mio.core.model.AgentBackend
import com.mio.state.ToolchainPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设置页卡片化后的纯逻辑：
 * 选中态只标一次、模型来源入口归属唯一、登录状态不泄露原始字段、工具链按钮与维护槽位规则。
 */
class AgentCardLogicTest {
    private val backends = AgentBackend.entries.filter { it != AgentBackend.NONE }

    @Test
    fun agentCardsMarkExactlyOneCurrentBackendAndNoneWhenUnselected() {
        for (current in backends) {
            val inUse = backends.filter { backend ->
                agentCardActionState(backend, current, installed = true, engineReady = true, working = false).inUse
            }
            assertEquals("当前后端 $current 只能有一张卡显示使用中", listOf(current), inUse)
        }
        assertTrue(backends.none { agentCardActionState(it, AgentBackend.NONE, installed = true, engineReady = true, working = false).inUse })
    }

    @Test
    fun inUseCardIsStaticTagWhileOtherCardsOfferUseButton() {
        val active = agentCardActionState(AgentBackend.DSH, AgentBackend.DSH, installed = true, engineReady = true, working = false)
        assertEquals("使用中", active.primaryLabel)
        assertTrue(active.primaryStatic)
        assertFalse(active.primaryEnabled)
        assertTrue(active.inUse)

        val idle = agentCardActionState(AgentBackend.CLAUDE_CODE, AgentBackend.DSH, installed = true, engineReady = true, working = false)
        assertEquals("使用", idle.primaryLabel)
        assertFalse(idle.primaryStatic)
        assertTrue(idle.primaryEnabled)
        assertFalse(idle.inUse)
        // 旧的“默认 / 已选”两套文案不能再出现。
        assertFalse(listOf("默认", "已选").contains(idle.primaryLabel))
        assertFalse(listOf("默认", "已选").contains(active.primaryLabel))
    }

    @Test
    fun maintenanceButtonFollowsInstallAndRuntimeState() {
        val installed = agentCardActionState(AgentBackend.CODEX, AgentBackend.DSH, installed = true, engineReady = true, working = false)
        assertEquals("更新", installed.maintenanceLabel)
        assertTrue(installed.maintenanceEnabled)

        val missing = agentCardActionState(AgentBackend.CODEX, AgentBackend.DSH, installed = false, engineReady = true, working = false)
        assertEquals("下载", missing.maintenanceLabel)
        assertTrue(missing.maintenanceEnabled)

        assertFalse(agentCardActionState(AgentBackend.CODEX, AgentBackend.DSH, installed = false, engineReady = false, working = false).maintenanceEnabled)
        assertFalse(agentCardActionState(AgentBackend.CODEX, AgentBackend.DSH, installed = true, engineReady = true, working = true).maintenanceEnabled)
    }

    @Test
    fun cardHeadStatusOnlyDescribesInstallationAndNeverRepeatsLogin() {
        assertEquals("已安装 · 1.2.3", agentInstallStatusText(AgentInstallInfo(reported = true, installed = true, version = "1.2.3")))
        assertEquals("已安装", agentInstallStatusText(AgentInstallInfo(reported = true, installed = true, version = "  ")))
        assertEquals("未安装 · 可装 2.0.0", agentInstallStatusText(AgentInstallInfo(reported = true, installed = false, installVersion = "2.0.0")))
        assertEquals("未安装", agentInstallStatusText(AgentInstallInfo(reported = true, installed = false)))
        assertEquals("安装中", agentInstallStatusText(AgentInstallInfo(reported = false, installed = false, installing = true)))
        assertEquals("未报告", agentInstallStatusText(AgentInstallInfo(reported = false, installed = false, engineReady = true)))
        assertEquals("等待运行时", agentInstallStatusText(AgentInstallInfo(reported = false, installed = false, engineReady = false)))

        val samples = listOf(
            AgentInstallInfo(reported = true, installed = true, version = "1.2.3"),
            AgentInstallInfo(reported = true, installed = false, installVersion = "2.0.0"),
            AgentInstallInfo(reported = false, installed = false, installing = true),
            AgentInstallInfo(reported = false, installed = false, engineReady = false),
        )
        assertTrue(samples.none { agentInstallStatusText(it).contains("登录") })
    }

    @Test
    fun installProgressIsMappedByStage() {
        assertEquals(1f, agentInstallProgressFraction("complete"))
        assertEquals(0.12f, agentInstallProgressFraction("starting"))
        assertEquals(0.45f, agentInstallProgressFraction("retrying"))
        assertEquals(0.65f, agentInstallProgressFraction("output"))
        assertEquals(0.25f, agentInstallProgressFraction("downloading"))
    }

    @Test
    fun sourceKindDecidesWhereEachEntryLives() {
        assertEquals(AgentSourceKind.SWITCHABLE, agentSourceKind(AgentBackend.DSH))
        assertEquals(AgentSourceKind.SWITCHABLE, agentSourceKind(AgentBackend.CLAUDE_CODE))
        assertEquals(AgentSourceKind.SWITCHABLE, agentSourceKind(AgentBackend.CODEX))
        assertEquals(AgentSourceKind.OFFICIAL_ONLY, agentSourceKind(AgentBackend.ANTIGRAVITY))
        assertNull(agentSourceKind(AgentBackend.NONE))

        // 模型来源分段只在可切换来源的 Claude Code / Codex 卡出现；DSH 与 Antigravity 不显示分段。
        val segmented = backends.filter { agentSourceKind(it) == AgentSourceKind.SWITCHABLE }
        assertEquals(listOf(AgentBackend.DSH, AgentBackend.CLAUDE_CODE, AgentBackend.CODEX), segmented)
        // “管理服务商 ›”只在 DSH（服务商）与 Claude Code / Codex（可切换来源）卡内各出现一次。
        val manageEntry = backends.filter {
            agentSourceKind(it) == AgentSourceKind.DSH_PROVIDER || agentSourceKind(it) == AgentSourceKind.SWITCHABLE
        }
        assertEquals(listOf(AgentBackend.DSH, AgentBackend.CLAUDE_CODE, AgentBackend.CODEX), manageEntry)
        // 只有官方登录的 Antigravity 既没有分段，也没有服务商管理入口。
        assertEquals(AgentSourceKind.OFFICIAL_ONLY, agentSourceKind(AgentBackend.ANTIGRAVITY))
    }

    @Test
    fun officialLoginStateUsesStatusViewThenFallsBackToSnapshot() {
        assertEquals(OfficialLoginState.LOGGED_IN, officialLoginState("ok", null))
        assertEquals(OfficialLoginState.LOGGED_OUT, officialLoginState(null, "missing"))
        assertEquals(OfficialLoginState.UNKNOWN, officialLoginState("unknown", "ok"))
        assertEquals(OfficialLoginState.LOGGED_IN, officialLoginState(null, "ok"))
        assertEquals(OfficialLoginState.LOADING, officialLoginState(null, null))
        assertEquals(OfficialLoginState.LOADING, officialLoginState("something-else", null))
    }

    @Test
    fun officialLoginLabelNeverLeaksRawStatusTokens() {
        assertEquals("官方账号 · 已登录", officialLoginLabel(OfficialLoginState.LOGGED_IN))
        assertEquals("官方账号 · 未登录", officialLoginLabel(OfficialLoginState.LOGGED_OUT))
        assertEquals("官方账号 · 登录状态未知", officialLoginLabel(OfficialLoginState.UNKNOWN))
        assertEquals("官方账号 · 正在读取登录状态", officialLoginLabel(OfficialLoginState.LOADING))
        OfficialLoginState.entries.forEach { state ->
            val label = officialLoginLabel(state)
            assertFalse(label == "ok" || label == "missing" || label.contains("当前账号：ok"))
        }
    }

    @Test
    fun officialAuthActionsCoverLoginReloginLogoutAndRespectBusy() {
        assertEquals(listOf(OfficialAuthAction.LOGIN), officialAuthActions(OfficialLoginState.LOGGED_OUT))
        assertEquals(listOf(OfficialAuthAction.RELOGIN, OfficialAuthAction.LOGOUT), officialAuthActions(OfficialLoginState.LOGGED_IN))
        assertEquals(listOf(OfficialAuthAction.RELOGIN, OfficialAuthAction.LOGOUT), officialAuthActions(OfficialLoginState.UNKNOWN))
        assertEquals(listOf(OfficialAuthAction.RELOGIN, OfficialAuthAction.LOGOUT), officialAuthActions(OfficialLoginState.LOADING))

        assertEquals("登录", officialAuthActionLabel(OfficialAuthAction.LOGIN))
        assertEquals("重新登录", officialAuthActionLabel(OfficialAuthAction.RELOGIN))
        assertEquals("退出登录", officialAuthActionLabel(OfficialAuthAction.LOGOUT))

        assertTrue(officialAuthActionEnabled(OfficialAuthAction.LOGIN, OfficialLoginState.LOGGED_OUT, working = false))
        assertFalse(officialAuthActionEnabled(OfficialAuthAction.LOGIN, OfficialLoginState.LOGGED_OUT, working = true))
        assertTrue(officialAuthActionEnabled(OfficialAuthAction.RELOGIN, OfficialLoginState.LOGGED_IN, working = false))
        assertTrue(officialAuthActionEnabled(OfficialAuthAction.LOGOUT, OfficialLoginState.LOGGED_IN, working = false))
        assertFalse(officialAuthActionEnabled(OfficialAuthAction.LOGOUT, OfficialLoginState.UNKNOWN, working = false))
        assertFalse(officialAuthActionEnabled(OfficialAuthAction.LOGOUT, OfficialLoginState.LOGGED_OUT, working = false))
        assertFalse(officialAuthActionEnabled(OfficialAuthAction.RELOGIN, OfficialLoginState.LOGGED_IN, working = true))
        assertFalse(officialAuthActionEnabled(OfficialAuthAction.LOGOUT, OfficialLoginState.LOGGED_IN, working = true))

        // 不支持退出登录时只保留“登录 / 重新登录”。
        assertEquals(listOf(OfficialAuthAction.LOGIN), officialAuthActions(OfficialLoginState.LOGGED_OUT, allowLogout = false))
        assertEquals(listOf(OfficialAuthAction.RELOGIN), officialAuthActions(OfficialLoginState.LOGGED_IN, allowLogout = false))
        assertTrue(officialLogoutSupported(AgentBackend.CLAUDE_CODE))
        assertTrue(officialLogoutSupported(AgentBackend.CODEX))
        assertTrue(officialLogoutSupported(AgentBackend.ANTIGRAVITY))
        assertTrue(officialLogoutSupported(AgentBackend.DSH))
    }

    @Test
    fun updateHintOnlyWhenOlderThanRecommended() {
        assertTrue(agentUpdateAvailable("1.6.1", "1.6.2"))
        assertTrue(agentUpdateAvailable("codex-cli 0.99.0", "0.179.0"))
        assertTrue(agentUpdateAvailable("0.3.0-rc.4", "0.3.0-rc.10"))
        assertTrue(agentUpdateAvailable("0.3.0-rc.4", "0.3.0"))
        assertFalse(agentUpdateAvailable("0.3.0", "0.3.0-rc.4"))
        assertFalse(agentUpdateAvailable("1.6.3", "1.6.2"))
        assertFalse(agentUpdateAvailable("1.6.2", "1.6.2"))
        assertFalse(agentUpdateAvailable(null, "1.6.2"))
    }

    @Test
    fun accountLabelOnlyAcceptsRealAccountIdentifiers() {
        assertNull(accountLabel(null, "  "))
        assertNull(accountLabel("ok"))
        assertNull(accountLabel("OK"))
        assertNull(accountLabel("ok."))
        assertNull(accountLabel("missing"))
        assertNull(accountLabel("unknown"))
        assertNull(accountLabel("登录成功"))
        assertNull(accountLabel("当前账号：ok"))
        assertNull(accountLabel("请打开浏览器完成登录"))
        assertNull(accountLabel("登录码 1234"))
        assertNull(accountLabel("https://example.com/login"))

        assertEquals("user@example.com", accountLabel("  user@example.com  "))
        assertEquals("alice", accountLabel("alice"))
        // 第一个候选是 ok 时继续找下一个真正的账号，而不是把 ok 显示出来。
        assertEquals("dev@example.com", accountLabel("ok", "dev@example.com"))
        // 确实没有账号信息时返回 null，界面不占一行。
        assertNull(accountLabel("missing", "登录成功", null))
    }

    @Test
    fun providerSourceLineUsesOneWordingForDshAndSwitchableBackends() {
        assertEquals("服务商：当前 DeepSeek", providerSourceLine("DeepSeek", hasCandidates = true, missingLabel = "服务商：未绑定"))
        assertEquals("服务商：当前 自建网关", providerSourceLine("  自建网关  ", hasCandidates = false, missingLabel = "服务商：未绑定"))
        assertEquals("服务商：尚未选择", providerSourceLine("  ", hasCandidates = true, missingLabel = "服务商：未绑定"))
        assertEquals("服务商：未绑定", providerSourceLine(null, hasCandidates = false, missingLabel = "服务商：未绑定"))
        assertEquals("服务商：没有兼容服务商", providerSourceLine(null, hasCandidates = false, missingLabel = "服务商：没有兼容服务商"))
    }

    @Test
    fun dshProviderNamePrefersSingleLiveBindingButFallsBackToHostSnapshot() {
        assertEquals("DeepSeek", dshProviderName("旧服务商", listOf("DeepSeek")))
        assertEquals("旧服务商", dshProviderName("旧服务商", emptyList()))
        assertEquals("DeepSeek", dshProviderName(null, listOf(" DeepSeek ", "")))
        assertEquals("主机当前", dshProviderName("主机当前", listOf("A", "B")))
        assertEquals("A", dshProviderName(null, listOf("A", "B")))
        assertNull(dshProviderName(null, listOf("  ")))
    }

    @Test
    fun toolchainActionIsSecondaryDownloadUninstallOrStaticProgress() {
        assertEquals(ToolchainActionState("卸载", enabled = true), toolchainActionState(ToolchainPhase.INSTALLED))
        assertEquals(ToolchainActionState("下载", enabled = true), toolchainActionState(ToolchainPhase.NOT_INSTALLED))
        assertEquals(ToolchainActionState("下载", enabled = true), toolchainActionState(ToolchainPhase.UNKNOWN))
        assertEquals(ToolchainActionState("下载", enabled = true), toolchainActionState(ToolchainPhase.ERROR))
        assertEquals(ToolchainActionState("安装中", enabled = false), toolchainActionState(ToolchainPhase.INSTALLING))
        assertEquals(ToolchainActionState("卸载中", enabled = false), toolchainActionState(ToolchainPhase.REMOVING))
    }
}
