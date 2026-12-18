package com.redtv.tv.feature.detail

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import com.redtv.tv.core.data.VideoDetailDto
import com.redtv.tv.ui.theme.RedtvTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DetailScreenComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun playAndEpisodesArePlacedBeforeLongDescription() {
        composeRule.setContent {
            RedtvTheme {
                DetailOverview(
                    detail = VideoDetailDto(
                        title = "测试影片",
                        description = "简介内容。".repeat(80),
                        lines = listOf(LineDto(episodes = (1..18).map { EpisodeDto(it) })),
                    ),
                    selectedLineIndex = 0,
                    resumeEpisode = 7,
                    waitingForSpeedTest = false,
                    playFocusModifier = Modifier,
                    episodeDownFocus = FocusRequester(),
                    onBack = {},
                    onPlay = {},
                    onEpisode = {},
                )
            }
        }

        val play = composeRule.onNodeWithTag("detail-play").getUnclippedBoundsInRoot()
        val episodes = composeRule.onNodeWithTag("detail-episodes").getUnclippedBoundsInRoot()
        val description = composeRule.onNodeWithTag("detail-description").getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("detail-play").assertIsDisplayed()
        composeRule.onNodeWithText("继续播放 第7集").assertIsDisplayed()
        assertTrue("episode selector should precede the description", episodes.top >= play.bottom)
        assertTrue("description should follow the episode selector", description.top >= episodes.bottom)
    }
}
