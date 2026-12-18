package com.deskone.data.image

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageSizingTest {
    @Test fun landscapeLongEdgeIsCappedAt2048KeepingAspectRatio() {
        assertEquals(2048 to 1365, ImageSizing.fit(4000, 2666, 2048))
        assertEquals(1365 to 2048, ImageSizing.fit(2666, 4000, 2048))
    }

    @Test fun smallImagesAreNotUpscaledAndSampleIsPowerOfTwo() {
        assertEquals(640 to 480, ImageSizing.fit(640, 480, 2048))
        assertEquals(1, ImageSizing.sampleSize(2048, 1024, 2048))
        assertEquals(2, ImageSizing.sampleSize(4096, 2048, 2048))
        assertEquals(4, ImageSizing.sampleSize(8192, 4096, 2048))
    }
}
