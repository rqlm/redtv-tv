package com.redtv.tv.feature.search

import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.redtv.tv.RedtvApp
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.di.LocalAppContainer
import com.redtv.tv.core.data.CollectSchedulePort
import com.redtv.tv.core.data.PlaybackPort
import com.redtv.tv.ui.AppNav
import com.redtv.tv.ui.theme.RedtvTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private class TestAppNoticer : AppNoticer {
    override val libraryReady: StateFlow<Boolean> = MutableStateFlow(true)
    override val videoGoneNotice: StateFlow<String?> = MutableStateFlow(null)
    override val libraryRecoveryNotice: StateFlow<String?> = MutableStateFlow(null)
    override fun notifyVideoGone(title: String?) = Unit
    override fun consumeVideoGoneNotice() = Unit
    override fun acknowledgeLibraryRecovery() = Unit
    override fun retryInitialize() = Unit
}

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class AppNavSearchRouteTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun homeSearchChipUsesProductionRouteAndSystemBackRestoresItsFocus() {
        setProductionAppNav()
        val searchChip = composeRule.onNodeWithText("搜索")
        composeRule.waitUntil(timeoutMillis = 15_000) {
            runCatching { searchChip.assertIsDisplayed() }.isSuccess
        }
        searchChip.assertIsDisplayed()
        searchChip.performSemanticsAction(SemanticsActions.RequestFocus)
        searchChip.assertIsFocused()
        searchChip.performKeyInput { pressKey(Key.DirectionCenter) }

        composeRule.onNodeWithText("搜索本地片库").assertIsDisplayed()
        composeRule.onNodeWithText("输入片名，搜索本地片库").assertIsDisplayed()

        composeRule.activity.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        check(composeRule.onAllNodesWithText("搜索本地片库").fetchSemanticsNodes().isEmpty()) {
            "Search route should be removed after system Back"
        }

        val restoredChip = composeRule.onNodeWithText("搜索")
        restoredChip.assertIsDisplayed()
        restoredChip.assertIsFocused()
        recordFocusLanding()
    }


    private fun setProductionAppNav() {
        val productionContainer = (
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as RedtvApp
        ).container
        val appContainer = AppContainer(
            repository = productionContainer.repository,
            backup = productionContainer.backup,
            noticed = TestAppNoticer(),
            playback = object : PlaybackPort {
                override fun watchStarted() = Unit
                override fun watchStopped() = Unit
                override fun onBuffering(active: Boolean) = Unit
                override fun onInteraction() = Unit
            },
            collectSchedule = CollectSchedulePort { },
        )
        composeRule.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            CompositionLocalProvider(LocalAppContainer provides appContainer) {
                RedtvTheme { AppNav() }
            }
        }
    }

    private fun recordFocusLanding() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val round = InstrumentationRegistry.getArguments().getString("evidenceRound") ?: "local"
        val timestamp = System.currentTimeMillis()
        val directory = checkNotNull(instrumentation.targetContext.getExternalFilesDir("search-evidence"))
        val file = File(directory, "$round-appnav-home-search-$timestamp.png")
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        @Suppress("DEPRECATION")
        val version = instrumentation.targetContext.packageManager
            .getPackageInfo(instrumentation.targetContext.packageName, 0).versionCode
        Log.i(
            "SearchAcceptance",
            "case=appnav-home-search target=search landed=true round=$round version=$version model=${Build.MODEL} timestamp=$timestamp screenshot=${file.name}"
        )
    }
}
