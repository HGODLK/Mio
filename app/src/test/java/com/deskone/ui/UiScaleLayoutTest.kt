package com.deskone.ui

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deskone.core.model.DeskLayoutMode
import com.deskone.core.model.DeskRatio
import com.deskone.core.model.UiScalePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 整体界面缩放的纯逻辑回归：缩放只放大 density，布局断点始终按未缩放的真实窗口尺寸判定。
 * 缩放后的 LocalDensity 下 BoxWithConstraints 量到的 dp 是“真实 dp ÷ scale”，
 * 用 UiScalePolicy.unscaledDp 乘回 scale 后再交给 DeskLayoutMode.from。
 */
class UiScaleLayoutTest {

    @Test
    fun scaleFollowsPolicyAndClampsToSupportedRange() {
        assertEquals(0.8f, UiScalePolicy.scale(80), 0.0001f)
        assertEquals(0.9f, UiScalePolicy.scale(90), 0.0001f)
        assertEquals(1.0f, UiScalePolicy.scale(100), 0.0001f)
        assertEquals(1.1f, UiScalePolicy.scale(110), 0.0001f)
        assertEquals(1.2f, UiScalePolicy.scale(120), 0.0001f)
        assertEquals(1.3f, UiScalePolicy.scale(130), 0.0001f)
        // 越界档位先被 clamp（并吸附到 10% 步长）再换算，避免异常比例进入 Density。
        assertEquals(0.8f, UiScalePolicy.scale(10), 0.0001f)
        assertEquals(1.3f, UiScalePolicy.scale(999), 0.0001f)
    }

    @Test
    fun scaledDensityOnlyScalesDensityAndKeepsFontScale() {
        val base = Density(2.5f, 1.15f)
        val at100 = scaledDeskDensity(base, 100)
        assertEquals(2.5f, at100.density, 0.0001f)
        assertEquals(1.15f, at100.fontScale, 0.0001f)

        val at130 = scaledDeskDensity(base, 130)
        assertEquals(3.25f, at130.density, 0.0001f)
        // fontScale 保持系统原值，否则 sp = density × fontScale 会把字号放大两次（1.3 × 1.3）。
        assertEquals(1.15f, at130.fontScale, 0.0001f)
        // 13sp 的像素值随 density 正好放大 1.3 倍。
        val basePx = 13f * at100.density * at100.fontScale
        val scaledPx = 13f * at130.density * at130.fontScale
        assertEquals(basePx * 1.3f, scaledPx, 0.001f)

        val at80 = scaledDeskDensity(base, 80)
        assertEquals(2.0f, at80.density, 0.0001f)
        assertEquals(1.15f, at80.fontScale, 0.0001f)
        // 非整档输入走 UiScalePolicy.scale 的 clamp/吸附。
        assertEquals(1.1f, scaledDeskDensity(base, 105).density / base.density, 0.0001f)
    }

    @Test
    fun unscaledDpRestoresRealWindowSizeMeasuredUnderScaledDensity() {
        val realWidth = 1280f
        val realHeight = 800f
        UiScalePolicy.STEPS.forEach { percent ->
            val scale = UiScalePolicy.scale(percent)
            // 模拟缩放后的 LocalDensity：BoxWithConstraints 量到的 dp 会变成真实 dp / scale。
            val measuredWidth = realWidth / scale
            val measuredHeight = realHeight / scale
            assertEquals(realWidth, UiScalePolicy.unscaledDp(measuredWidth, percent), 0.01f)
            assertEquals(realHeight, UiScalePolicy.unscaledDp(measuredHeight, percent), 0.01f)
        }
    }

    @Test
    fun wide16x10TabletKeepsWideLayoutAtEveryUiScale() {
        // 1280×800dp 典型平板，以及 960×600dp 较小 16:10 窗口（130% 下直接拿量到的 738dp 会误判 PHONE）。
        val tablets = listOf(1280f to 800f, 1024f to 640f, 960f to 600f)
        listOf(80, 100, 130).forEach { percent ->
            val scale = UiScalePolicy.scale(percent)
            tablets.forEach { (realWidth, realHeight) ->
                val mode = DeskLayoutMode.from(
                    UiScalePolicy.unscaledDp(realWidth / scale, percent).dp,
                    UiScalePolicy.unscaledDp(realHeight / scale, percent).dp,
                )
                assertEquals("平板 ${realWidth}x${realHeight}dp @ $percent% 应保持 WIDE_16_10", DeskRatio.WIDE_16_10, mode.ratio)
            }
        }
        // 回归护栏：不做还原时，960×600dp 在 130% 下会被误判成 PHONE，正是本测试要防的问题。
        val naive = DeskLayoutMode.from((960f / 1.3f).dp, (600f / 1.3f).dp)
        assertEquals(DeskRatio.PHONE, naive.ratio)
    }

    @Test
    fun phoneKeepsPhoneLayoutAtEveryUiScale() {
        val phones = listOf(412f to 915f, 600f to 900f)
        listOf(80, 100, 130).forEach { percent ->
            val scale = UiScalePolicy.scale(percent)
            phones.forEach { (realWidth, realHeight) ->
                val mode = DeskLayoutMode.from(
                    UiScalePolicy.unscaledDp(realWidth / scale, percent).dp,
                    UiScalePolicy.unscaledDp(realHeight / scale, percent).dp,
                )
                assertEquals("手机 ${realWidth}x${realHeight}dp @ $percent% 应保持 PHONE", DeskRatio.PHONE, mode.ratio)
            }
        }
    }

    @Test
    fun unscaledMeasurementGivesSameModeAsCorrectedScaledMeasurement() {
        // 生产代码在未缩放的顶层 BoxWithConstraints 直接量真实尺寸；这里验证它与“缩放后测量再还原”结果一致。
        val sizes = listOf(1280f to 800f, 960f to 600f, 600f to 900f, 1280f to 760f, 1024f to 768f)
        UiScalePolicy.STEPS.forEach { percent ->
            val scale = UiScalePolicy.scale(percent)
            sizes.forEach { (realWidth, realHeight) ->
                val direct = DeskLayoutMode.from(realWidth.dp, realHeight.dp)
                val corrected = DeskLayoutMode.from(
                    UiScalePolicy.unscaledDp(realWidth / scale, percent).dp,
                    UiScalePolicy.unscaledDp(realHeight / scale, percent).dp,
                )
                assertEquals("${realWidth}x${realHeight}dp @ $percent%", direct.ratio, corrected.ratio)
            }
        }
    }
}
