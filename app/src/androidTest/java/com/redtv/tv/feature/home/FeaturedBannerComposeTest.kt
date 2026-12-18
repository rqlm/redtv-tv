package com.redtv.tv.feature.home

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.ui.theme.RedtvTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeaturedBannerComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun focusedBannerFramesOnlyTheCurrentPage() {
        lateinit var scrollToPage: (Int) -> Unit
        lateinit var currentScrollValue: () -> Int
        lateinit var measuredPageWidth: () -> Int
        composeRule.setContent {
            val scroll = rememberScrollState()
            val pageWidth = remember { mutableIntStateOf(0) }
            currentScrollValue = { scroll.value }
            measuredPageWidth = { pageWidth.intValue }
            scrollToPage = { page ->
                composeRule.runOnUiThread {
                    scroll.dispatchRawDelta((page * pageWidth.intValue - scroll.value).toFloat())
                }
            }
            RedtvTheme {
                FeaturedBanner(
                    videos = listOf(
                        VideoBriefDto(id = 1, title = "当前页"),
                        VideoBriefDto(id = 2, title = "相邻页"),
                    ),
                    onVideoClick = {},
                    hScroll = scroll,
                    onPageWidth = { pageWidth.intValue = it },
                    focused = true,
                    onFocusChange = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("featured-focus-ring", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithTag("featured-focus-ring", useUnmergedTree = true).assertCountEquals(1)

        scrollToPage(1)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            currentScrollValue() == measuredPageWidth()
        }
        val currentPageFrame = composeRule
            .onAllNodesWithTag("featured-focus-ring", useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        assertTrue("focus frame should follow the scrolled page", currentPageFrame.boundsInRoot.left >= 0f)
    }
}
