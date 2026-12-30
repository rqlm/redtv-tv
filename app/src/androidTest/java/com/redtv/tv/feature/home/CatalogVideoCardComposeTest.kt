package com.redtv.tv.feature.home

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.VideoBriefDto
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class CatalogVideoCardComposeTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun sameSlotHoldsFocusAcrossWaitFailureRetryAndSuccess() {
        val requester = FocusRequester()
        val placeholder = VideoBriefDto.placeholder(7)
        var card by mutableStateOf(CatalogCard(placeholder, CatalogAction.Loading))
        val actions = mutableListOf<String>()
        composeRule.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            CatalogVideoCard(
                card = card, onVideoClick = { actions += "open-$it" },
                onRetryPage = { actions += "retry" }, onReloadCard = { actions += "reload" },
                modifier = Modifier.width(120.dp).focusRequester(requester).testTag("slot")
            )
        }
        composeRule.runOnIdle { requester.requestFocus() }
        val slot = composeRule.onNodeWithTag("slot")
        slot.assertIsNotEnabled().performKeyInput { pressKey(Key.DirectionCenter) }
        slot.performKeyInput { keyDown(Key.DirectionCenter) }
        composeRule.runOnIdle {
            assertEquals(emptyList<String>(), actions)
            card = CatalogCard(placeholder, CatalogAction.Retry)
        }
        slot.performKeyInput { keyUp(Key.DirectionCenter) }
        composeRule.runOnIdle { assertEquals(emptyList<String>(), actions) }
        slot.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.runOnIdle {
            assertEquals(listOf("retry"), actions)
            card = CatalogCard(placeholder, CatalogAction.Reload)
        }
        slot.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.runOnIdle {
            assertEquals(listOf("retry", "reload"), actions)
            card = CatalogCard(placeholder.copy(title = "测试条目"), CatalogAction.Open)
        }
        slot.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.runOnIdle { assertEquals(listOf("retry", "reload", "open-7"), actions) }
    }
}
