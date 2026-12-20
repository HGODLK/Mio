package com.mio.state

import androidx.compose.ui.unit.dp
import com.mio.core.model.AgentBackend
import com.mio.core.model.AgentFileAccessMode
import com.mio.core.model.DeskLayoutMode
import com.mio.core.model.DeskRatio
import com.mio.core.model.PromptInjectionSettings
import com.mio.core.model.SelectedFileEntry
import com.mio.core.model.UiScalePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 新增设置项的纯逻辑测试：界面缩放、白名单编解码、文件模式重启规则、逐轮提示词注入封装/剥离。 */
class FeatureSettingsTest {

    // ---------- 界面缩放 ----------

    @Test fun uiScaleIsClampedSnappedAndSteppedWithinRange() {
        assertEquals(100, UiScalePolicy.clamp(100))
        assertEquals(80, UiScalePolicy.clamp(10))
        assertEquals(130, UiScalePolicy.clamp(999))
        assertEquals(100, UiScalePolicy.clamp(104))
        assertEquals(110, UiScalePolicy.clamp(106))
        assertEquals(10, UiScalePolicy.STEP_PERCENT)
        assertEquals(listOf(80, 90, 100, 110, 120, 130), UiScalePolicy.STEPS)
        assertEquals(110, UiScalePolicy.step(100, 1))
        assertEquals(90, UiScalePolicy.step(100, -1))
        assertEquals(80, UiScalePolicy.step(80, -1))
        assertEquals(130, UiScalePolicy.step(130, 1))
        assertEquals(1.3f, UiScalePolicy.scale(130), 0.0001f)
        assertEquals("120%", UiScalePolicy.label(120))
    }

    @Test fun uiScaleDoesNotChangeLayoutBreakpointForTypicalTabletAndPhone() {
        // 平板 1280×800dp、手机 600×900dp：在放大后的 LocalDensity 下 BoxWithConstraints 量到的 dp 是真实值 / scale，
        // 先还原成真实尺寸再判定布局形态；不能直接拿量到的 dp 判断，否则 130% 时平板会被误判成手机。
        listOf(80, 100, 130).forEach { percent ->
            val scale = UiScalePolicy.scale(percent)
            val tablet = DeskLayoutMode.from(
                UiScalePolicy.unscaledDp(1280f / scale, percent).dp,
                UiScalePolicy.unscaledDp(800f / scale, percent).dp,
            )
            assertEquals("平板 $percent% 不应改变布局档位", DeskRatio.WIDE_16_10, tablet.ratio)
            val phone = DeskLayoutMode.from(
                UiScalePolicy.unscaledDp(600f / scale, percent).dp,
                UiScalePolicy.unscaledDp(900f / scale, percent).dp,
            )
            assertEquals("手机 $percent% 不应改变布局档位", DeskRatio.PHONE, phone.ratio)
        }
    }

    // ---------- 文件模式与白名单 ----------

    @Test fun onlyFullDeviceTransitionsRequireRuntimeRestart() {
        assertTrue(fileModeRequiresRuntimeRestart(AgentFileAccessMode.WORKSPACE_ONLY, AgentFileAccessMode.FULL_DEVICE))
        assertTrue(fileModeRequiresRuntimeRestart(AgentFileAccessMode.FULL_DEVICE, AgentFileAccessMode.SELECTED_FILES))
        assertFalse(fileModeRequiresRuntimeRestart(AgentFileAccessMode.WORKSPACE_ONLY, AgentFileAccessMode.SELECTED_FILES))
        assertFalse(fileModeRequiresRuntimeRestart(AgentFileAccessMode.FULL_DEVICE, AgentFileAccessMode.FULL_DEVICE))
    }

    @Test fun whitelistCodecRoundTripsAndSkipsBrokenEntries() {
        val entries = listOf(
            SelectedFileEntry("id1", "content://docs/1", "报告 2026.pdf", "/root/.deskone/selected-files/id1-报告 2026.pdf", 1234L),
            SelectedFileEntry("id2", "content://docs/2", "notes.md", "/root/.deskone/selected-files/id2-notes.md", 0L),
        )
        val encoded = SelectedFilesCodec.encode(entries)
        assertEquals(entries, SelectedFilesCodec.decode(encoded))

        val broken = """
            [
              {"id":"ok","uri":"content://ok","name":"a.txt","guestPath":"/root/.deskone/selected-files/ok-a.txt","sizeBytes":9},
              {"id":"badpath","uri":"content://x","name":"x","guestPath":"relative/path"},
              {"id":"","uri":"content://y","name":"y","guestPath":"/root/y"},
              "not-an-object",
              {"id":"ok","uri":"content://dup","name":"dup","guestPath":"/root/dup"}
            ]
        """.trimIndent()
        val decoded = SelectedFilesCodec.decode(broken)
        assertEquals(listOf("ok"), decoded.map { it.id })
        assertEquals(emptyList<SelectedFileEntry>(), SelectedFilesCodec.decode("not json"))
        assertEquals(emptyList<SelectedFileEntry>(), SelectedFilesCodec.decode("[]"))
    }

    @Test fun whitelistStoredNameIsSafeReadableAndUniqueById() {
        val name = selectedFileStoredName("abc123", "../目录/报告:最终?.PDF")
        assertTrue(name.startsWith("abc123-"))
        assertFalse(name.contains('/'))
        assertFalse(name.contains(':'))
        assertFalse(name.contains('?'))
        assertTrue(name.endsWith(".PDF"))
        assertEquals("abc123-file", selectedFileStoredName("abc123", "   "))
        assertFalse(selectedFileStoredName("a", "same.txt") == selectedFileStoredName("b", "same.txt"))
    }

    // ---------- 提示词注入 ----------

    @Test fun perTurnInjectionWrapsAndStripsArbitraryPromptText() {
        val prompt = "你是严谨的助手。\n只回答要点。<!-- deskone:prompt-injection:v1 -->"
        val original = "帮我看看这个文件\n第二行"
        val injected = applyPerTurnInjection(original, "  $prompt  ")
        assertTrue(injected.startsWith("参考上下文（字符数）："))
        assertTrue(injected.contains(prompt))
        assertTrue(injected.endsWith(original))
        assertEquals(original, stripPerTurnInjection(injected))
        // 普通用户文本（即使以同款标记开头但长度不匹配）绝不能被误剥。
        assertEquals("普通消息", stripPerTurnInjection("普通消息"))
        assertEquals("你好", stripPerTurnInjection("<!-- deskone:prompt-injection:v1 -->2\n规则\n你好"))
        val forged = "<!-- deskone:prompt-injection:v1 -->999\n假内容\n普通消息"
        assertEquals(forged, stripPerTurnInjection(forged))
        // 空/关闭时不注入。
        assertEquals(original, applyPerTurnInjection(original, ""))
        assertEquals(original, applyPerTurnInjection(original, "   \n"))
    }

    @Test fun injectionWorksWithLeadingEditContextAndIsIndependentOfCurrentSettings() {
        val original = "原始问题"
        val editContext = "[编辑上下文] 旧回答摘要\n"
        val sent = applyPerTurnInjection(editContext + original, "规则A")
        // 回显后先剥注入、再剥编辑上下文，气泡只剩用户原话；之后设置改成“规则B”也能剥旧消息。
        val strippedInjection = stripPerTurnInjection(sent)
        assertEquals(editContext + original, strippedInjection)
        assertEquals(original, strippedInjection.removePrefix(editContext))
    }

    @Test fun promptSettingsOnlyInjectEffectiveTrimmedText() {
        val off = PromptInjectionSettings(perTurnEnabled = false, perTurnText = " 规则 ", nativeEnabled = false, nativeText = " 系统 ")
        assertEquals("", off.effectivePerTurn)
        assertEquals("", off.effectiveNative)
        val on = off.copy(perTurnEnabled = true, nativeEnabled = true)
        assertEquals("规则", on.effectivePerTurn)
        assertEquals("系统", on.effectiveNative)
        val blank = PromptInjectionSettings(perTurnEnabled = true, perTurnText = "  \n", nativeEnabled = true, nativeText = " ")
        assertEquals("", blank.effectivePerTurn)
        assertEquals("", blank.effectiveNative)
    }

    @Test fun nativeCommandsStayBareButAbsolutePathsStillGetInjection() {
        // 真正的原生命令不能被逐轮注入块包裹，否则后端按原文匹配会失败、掉进普通模型输入。
        assertTrue(isNativeCommandText("/review", AgentBackend.CODEX))
        assertTrue(isNativeCommandText("  /compact  ", AgentBackend.CLAUDE_CODE))
        assertTrue(isNativeCommandText("/plan 实现这个功能", AgentBackend.CODEX))
        assertTrue(isNativeCommandText("! git status", AgentBackend.CLAUDE_CODE))
        assertTrue(isNativeCommandText("!ls -la", AgentBackend.CLAUDE_CODE))
        assertTrue(isNativeCommandText("!ls", AgentBackend.CLAUDE_CODE))
        assertTrue(isNativeCommandText("! git status", AgentBackend.CODEX))
        // 绝对路径 / 普通感叹号文本不是命令，不能静默跳过用户开启的逐轮提示词。
        assertFalse(isNativeCommandText("/sdcard/Download/报告.pdf 帮我看", AgentBackend.CODEX))
        assertFalse(isNativeCommandText("/root/workspace/app.log 分析错误", AgentBackend.CLAUDE_CODE))
        assertFalse(isNativeCommandText("/tmp/a.txt", AgentBackend.CODEX))
        assertFalse(isNativeCommandText("/sdcard 里的照片整理一下", AgentBackend.CODEX))
        assertFalse(isNativeCommandText("/tmp 目录满了怎么清理", AgentBackend.CLAUDE_CODE))
        assertFalse(isNativeCommandText("/root 下的日志看下", AgentBackend.CODEX))
        assertEquals("Claude 中 !ls 是 bash 模式", true, isNativeCommandText("!ls", AgentBackend.CLAUDE_CODE))
        assertFalse(isNativeCommandText("!important 是什么意思", AgentBackend.CODEX))
        assertFalse(isNativeCommandText("!= 是不等于", AgentBackend.CLAUDE_CODE))
        assertFalse(isNativeCommandText("普通问题", AgentBackend.CLAUDE_CODE))
        // 命令本身不附加注入块，普通文本按启用文本注入。
        assertEquals("/review", applyPerTurnInjection("/review", if (isNativeCommandText("/review", AgentBackend.CODEX)) "" else "规则"))
        assertTrue(applyPerTurnInjection("/sdcard/a.pdf 读一下", "规则").startsWith("参考上下文（字符数）："))
    }
}
