package com.redtv.tv.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [PlayerErrorPanel] 分区的渲染回归：整页三选一的顺序（下架 > 终态错误 > 加载）与重试回调。
 *
 * 三选一顺序不是随手写的：下架页与错误页都盖住整块画面，顺序错了会出现
 * "已下架的片还在提示按确定重试本集"这种把人往死路上引的文案。
 */
@RunWith(AndroidJUnit4::class)
class PlayerErrorPanelComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setPanel(state: PlayerUiState, onRetry: () -> Unit = {}) {
        composeRule.setContent {
            PlayerErrorPanel(state = state, onRetry = onRetry)
        }
    }

    /** 错误页：终态文案、重试指引与「重试」按钮同屏，点击按钮必须回调重试 */
    @Test
    fun playerErrorPanel_showsMessageAndRoutesRetry() {
        val state = PlayerUiState(
            videoId = 7L,
            episodeIndex = 0,
            isLoading = false,
            errorMessage = "本集所有线路暂时无法播放"
        )
        var retried = 0
        setPanel(state, onRetry = { retried++ })

        composeRule.mainClock.advanceTimeBy(10_000)
        composeRule.onNodeWithText("本集所有线路暂时无法播放").assertIsDisplayed()
        composeRule.onNodeWithText("按【确定】重试本集，按【返回】返回选集").assertIsDisplayed()

        composeRule.onNodeWithText("重试本集").performClick()
        assertEquals("点击重试没有回调 onRetry", 1, retried)
    }

    /** 起播前加载态：只给一句找片源的提示，不能出现重试按钮 */
    @Test
    fun playerErrorPanel_loadingShowsFindingSourceHintWithoutRetry() {
        val state = PlayerUiState(videoId = 1L, episodeIndex = 0, isLoading = true)
        setPanel(state)

        composeRule.onNodeWithText("正在为您找片源…").assertIsDisplayed()
        composeRule.onNodeWithText("重试本集").assertDoesNotExist()
    }

    /** 条目被清退：走 GoneHint，带片名与"正在返回首页"，且不能残留重试指引 */
    @Test
    fun playerErrorPanel_goneShowsGoneHintAndHidesRetry() {
        val state = PlayerUiState(
            videoId = 1L,
            episodeIndex = 0,
            isLoading = false,
            videoGone = true,
            goneTitle = "测试片"
        )
        setPanel(state)

        composeRule.onNodeWithText("《测试片》已下架，正在返回首页").assertIsDisplayed()
        composeRule.onNodeWithText("重试本集").assertDoesNotExist()
        composeRule.onNodeWithText("按【确定】重试本集，按【返回】返回选集").assertDoesNotExist()
    }

    /**
     * 下架压过错误：清退是既成事实，重试本集是死路；
     * 两者同时在场时只能给下架页，否则等于让人按一个注定失败的键。
     */
    @Test
    fun playerErrorPanel_goneWinsOverErrorMessage() {
        val state = PlayerUiState(
            videoId = 1L,
            episodeIndex = 0,
            isLoading = true,
            errorMessage = "读取详情失败",
            videoGone = true,
            goneTitle = null
        )
        setPanel(state)

        composeRule.onNodeWithText("该影片已下架，正在返回首页").assertIsDisplayed()
        composeRule.onNodeWithText("读取详情失败").assertDoesNotExist()
        composeRule.onNodeWithText("正在为您找片源…").assertDoesNotExist()
    }

    /** 错误压过加载：终态文案在，就不能再显示"正在找片源"的过场词 */
    @Test
    fun playerErrorPanel_errorWinsOverLoading() {
        val state = PlayerUiState(
            videoId = 1L,
            episodeIndex = 0,
            isLoading = true,
            errorMessage = "网络异常，请稍后重试"
        )
        setPanel(state)

        composeRule.onNodeWithText("网络异常，请稍后重试").assertIsDisplayed()
        composeRule.onNodeWithText("正在为您找片源…").assertDoesNotExist()
    }
}
