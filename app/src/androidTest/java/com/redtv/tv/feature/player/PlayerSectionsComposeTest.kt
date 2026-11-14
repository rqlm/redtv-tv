package com.redtv.tv.feature.player

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 播放页拆分后的分区渲染回归：直接驱动抽出的 [PlayerOsd] 与 [PlayerErrorPanel]。
 *
 * 全部用构造出来的 [PlayerUiState] 驱动，不碰 ViewModel、不碰 ExoPlayer，也不使用 mockk：
 * 本机 emulator-5554 不支持设备端 mockk 的 JVMTI agent（见 HomeScreenComposeTest 的注释），
 * 纯 Composable 让这两条用例不依赖任何运行环境。
 */
@RunWith(AndroidJUnit4::class)
class PlayerSectionsComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** OSD 可见：片名、集数、进度时间与按键说明都要在位 */
    @Test
    fun playerOsd_showsTitleEpisodeAndProgressWhenVisible() {
        val state = PlayerUiState(
            videoId = 1L,
            episodeIndex = 3,
            title = "测试片",
            streamUrl = "https://example.com/a.m3u8"
        )
        composeRule.setContent {
            PlayerOsd(
                state = state,
                osdShown = true,
                buffering = false,
                seriesEnded = false,
                userPaused = false,
                playing = true,
                positionMs = 125_000L,
                durationMs = 600_000L,
                pendingSeekMs = null,
                flashText = ""
            )
        }

        composeRule.onNodeWithText("测试片").assertIsDisplayed()
        composeRule.onNodeWithText("第3集 · 共0集").assertIsDisplayed()
        composeRule.onNodeWithText("02:05").assertIsDisplayed()
        composeRule.onNodeWithText("10:00").assertIsDisplayed()
        composeRule.onNodeWithText("遥控器：确定＝暂停/播放　左/右＝快退/快进15秒　上/下＝换集")
            .assertIsDisplayed()
    }

    /**
     * OSD 收起后按键说明必须消失，但快进气泡仍要看得见：
     * 气泡是"按下去就有反馈"的唯一线索，不能被控制层的显隐一起带走。
     */
    @Test
    fun playerOsd_keepsFlashBubbleAfterControlsHidden() {
        val state = PlayerUiState(
            videoId = 1L,
            episodeIndex = 1,
            title = "测试片",
            streamUrl = "https://example.com/a.m3u8"
        )
        composeRule.setContent {
            PlayerOsd(
                state = state,
                osdShown = false,
                buffering = false,
                seriesEnded = false,
                userPaused = false,
                playing = true,
                positionMs = 0L,
                durationMs = 0L,
                pendingSeekMs = null,
                flashText = "快进 15 秒"
            )
        }

        composeRule.onNodeWithText("快进 15 秒").assertIsDisplayed()
        composeRule.onAllNodesWithText("遥控器：确定＝暂停/播放　左/右＝快退/快进15秒　上/下＝换集")
            .assertCountEquals(0)
    }

    /** 错误页：终态文案、重试指引与「重试」按钮同屏，点击按钮必须回调重试 */
    @Test
    fun playerErrorPanel_showsMessageAndRoutesRetry() {
        val state = PlayerUiState(
            videoId = 7L,
            episodeIndex = 0,
            isLoading = false,
            errorMessage = "所有线路都无法播放，正在退回详情页另选线路"
        )
        var retried = 0
        composeRule.setContent {
            PlayerErrorPanel(state = state, onRetry = { retried++ })
        }

        composeRule.onNodeWithText("所有线路都无法播放，正在退回详情页另选线路").assertIsDisplayed()
        composeRule.onNodeWithText("按遥控器【确定】键将重试全部线路").assertIsDisplayed()

        composeRule.onNodeWithText("重试").performClick()
        assertTrue("点击重试没有回调 onRetry", retried == 1)
    }
}
