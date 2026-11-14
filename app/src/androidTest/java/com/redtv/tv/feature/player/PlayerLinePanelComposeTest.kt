package com.redtv.tv.feature.player

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [PlayerLinePanel] 分区的渲染回归：只承载自动换线提示，空值时不铺任何节点。
 *
 * "空值不铺节点"是有意义的：这一层是 `fillMaxSize` 的浮层，若在 notice 为 null 时仍画一层
 * 空白 Box，虽不可见但会参与命中与语义树，后续在播放页加焦点元素时容易踩到。
 */
@RunWith(AndroidJUnit4::class)
class PlayerLinePanelComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun playerLinePanel_showsNoticeWhenPresent() {
        composeRule.setContent {
            PlayerLinePanel(notice = "线路卡顿，正在自动切换")
        }

        composeRule.onNodeWithText("线路卡顿，正在自动切换").assertIsDisplayed()
    }

    @Test
    fun playerLinePanel_rendersNothingWhenNoticeIsNull() {
        composeRule.setContent {
            Text("播放画面占位")
            PlayerLinePanel(notice = null)
        }

        composeRule.onNodeWithText("播放画面占位").assertIsDisplayed()
        composeRule.onNodeWithText("线路卡顿，正在自动切换").assertDoesNotExist()
    }
}
