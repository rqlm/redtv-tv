package com.redtv.tv.trainer

import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewMotionTest {
    @Test fun pageOffersStaticCompactAndDarkAlternatives() {
        val html = ReviewPage.page("<p>状态</p>")
        assertTrue(html.contains("prefers-reduced-motion: reduce"))
        assertTrue(html.contains("prefers-color-scheme: dark"))
        assertTrue(html.contains("width=device-width"))
        assertTrue(html.contains("role=\"status\""))
    }
}
