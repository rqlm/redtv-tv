package com.redtv.tv.ui.components

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.compose.LocalImageLoader
import coil.intercept.Interceptor
import coil.size.Size
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.ui.theme.RedtvTheme
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class TvControlsTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun remoteConfirmActivatesFocusedButtonExactlyOnce() {
        var clicks = 0
        rule.setContent {
            val input = LocalInputModeManager.current
            SideEffect { input.requestInputMode(InputMode.Keyboard) }
            RedtvTheme { BigButton("开始播放", onClick = { clicks++ }) }
        }
        val action = rule.onNodeWithText("开始播放")
        action.performSemanticsAction(SemanticsActions.RequestFocus)
        action.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        rule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun posterUsesMeasuredPixelsAndTwoBadgesDoNotCoverEachOther() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val requested = AtomicReference<Size>()
        val loader = ImageLoader.Builder(context).components {
            add(Interceptor { chain ->
                requested.set(chain.size)
                chain.proceed(chain.request)
            })
        }.build()
        try {
            rule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f), LocalImageLoader provides loader) {
                    RedtvTheme {
                        VideoCard(
                            video = VideoBriefDto(
                                id = 3, title = "测试片", episodeCount = 128,
                                coverUrl = "android.resource://com.redtv.tv/mipmap/ic_launcher"
                            ),
                            badge = "看到第126集", modifier = Modifier.width(120.dp), onClick = {}
                        )
                    }
                }
            }
            rule.waitUntil(5_000) { requested.get() != null }
            assertEquals(Size(240, 353), requested.get())
            fun bounds(text: String) = rule.onNodeWithText(text, useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertFalse(bounds("看到第126集").overlaps(bounds("128集")))
        } finally {
            loader.shutdown()
        }
    }
}
