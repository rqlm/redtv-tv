package com.redtv.tv

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.redtv.tv.ui.theme.LocalMotionEnabled
import com.redtv.tv.ui.theme.MotionOverlay
import org.junit.Rule
import org.junit.Test

class OverlayMotionTest {
    @get:Rule val rule = createComposeRule()

    @Test fun interruptedExitKeepsOnlyLatestMessage() {
        val message = mutableStateOf<String?>("缓冲")
        rule.setContent { MotionOverlay(message.value) { Text(it) } }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { message.value = null }
        rule.mainClock.advanceTimeBy(48)
        rule.onNodeWithText("缓冲").assertExists()
        rule.runOnUiThread { message.value = "暂停" }
        rule.mainClock.advanceTimeBy(32)
        rule.onNodeWithText("缓冲").assertDoesNotExist()
        rule.onAllNodesWithText("暂停").assertCountEquals(1)
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { message.value = null }
        rule.onNodeWithText("暂停").assertDoesNotExist()
    }

    @Test fun reduceMotionRemovesMessageInOneFrame() {
        val message = mutableStateOf<String?>("已完成")
        rule.setContent {
            CompositionLocalProvider(LocalMotionEnabled provides false) {
                MotionOverlay(message.value) { Text(it) }
            }
        }
        rule.onNodeWithText("已完成").assertExists()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { message.value = null }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("已完成").assertDoesNotExist()
    }
}
