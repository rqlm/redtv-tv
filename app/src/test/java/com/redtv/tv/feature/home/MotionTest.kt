package com.redtv.tv.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

class MotionTest {
    @Test fun indicatorTracksDragWithoutSnappingToAnInteger() {
        assertEquals(0.5f, bannerPosition(150, 300, 3), 0f)
        assertEquals(1.75f, bannerPosition(525, 300, 3), 0f)
    }

    @Test fun resizeAndRemovalClampToExistingPages() {
        assertEquals(0f, bannerPosition(100, 0, 3), 0f)
        assertEquals(0f, bannerPosition(100, 5, 0), 0f)
        assertEquals(1f, bannerPosition(900, 300, 2), 0f)
        assertEquals(0f, bannerPosition(-20, 300, 2), 0f)
    }
}
