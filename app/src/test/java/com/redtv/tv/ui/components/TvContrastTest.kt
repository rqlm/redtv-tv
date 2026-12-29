package com.redtv.tv.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.redtv.tv.ui.theme.RedtvTokens
import org.junit.Assert.assertTrue
import org.junit.Test

class TvContrastTest {
    @Test
    fun actionLabelsStayReadableOnGlassOverWhite() {
        val ink = RedtvTokens.GlassPrimary.compositeOver(Color.White)
        val brightest = RedtvTokens.GlassLight.compositeOver(ink)
        assertTrue(1.05f / (brightest.luminance() + 0.05f) >= 4.5f)
    }

    @Test
    fun bufferingIndicatorAndTextStayReadableOverWhiteVideo() {
        val brightest = RedtvTokens.ScrimSoft.compositeOver(Color.White)
        fun contrast(ink: Color) = (ink.luminance() + 0.05f) / (brightest.luminance() + 0.05f)
        val spinner = contrast(RedtvTokens.CrimsonText)
        assertTrue("loading indicator contrast = $spinner", spinner >= 3f)
        assertTrue(contrast(RedtvTokens.Ivory) >= 4.5f)
    }
}
