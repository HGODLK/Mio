package com.mio.ui

import com.mio.ui.components.slideTarget
import org.junit.Assert.*
import org.junit.Test

class SlideRowTest {
    @Test fun 完整可见时不滚动() = assertNull(slideTarget(100, 160, 50, 300, 20, 400))
    @Test fun 露出右侧半截的标签() = assertEquals(80, slideTarget(300, 360, 0, 300, 20, 400))
    @Test fun 露出左侧半截的标签() = assertEquals(80, slideTarget(100, 160, 120, 300, 20, 400))
    @Test fun 首尾不越界() {
        assertEquals(0, slideTarget(0, 60, 30, 300, 20, 400))
        assertEquals(400, slideTarget(640, 700, 0, 300, 20, 400))
        assertNull(slideTarget(0, 60, 0, 300, 20, 400))
    }
    @Test fun 比可视区还宽时露出开头() = assertEquals(80, slideTarget(100, 600, 0, 300, 20, 400))
}
