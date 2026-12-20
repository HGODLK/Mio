package com.mio.ui.startup

import com.mio.state.initialization.AgentInitializationState as Init
import org.junit.Assert.*
import org.junit.Test

class MioLaunchTest {
    @Test fun configurationButtonStaysBelowLettersAndWithinWindow() {
        for ((width, height) in listOf(320f to 640f, 900f to 320f, 1280f to 800f, 600f to 240f)) {
            val z = minOf(width / 245, height / 232, 2.12f)
            val top = setupButtonTop(height, z)
            assertTrue(top > height * .46f + 36 * z)
            assertTrue(top + 46 <= height)
        }
    }

    @Test fun waveRejoinsLettersAtCycleBoundaryAndDuringExit() {
        for (i in 0..2) {
            assertEquals(0f, launchWave(0f, i, 0f), .0001f)
            assertEquals(1f, launchWave(1100f, i, 0f), .0001f)
            assertEquals(0f, launchWave(3480f, i, 0f), .0001f)
            for (t in 0..3480 step 37) assertEquals(0f, launchWave(t.toFloat(), i, 1f), .0001f)
        }
        assertTrue(launchWave(320f, 0, 0f) > launchWave(320f, 2, 0f))
    }

    @Test fun statusUsesActualStage() {
        val stages = listOf(Init.Idle, Init.PreparingRuntime, Init.ConnectingHost, Init.ResolvingBackend,
            Init.ResolvingProvider, Init.PreparingSession, Init.ResolvingCapabilities, Init.ApplyingPreferences,
            Init.ConfigurationRequired)
        assertEquals(stages.size, stages.map { it.launchLabel() }.distinct().size)
        assertEquals("连接超时", Init.Failed("连接超时", true).launchLabel())
    }
}
