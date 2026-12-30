package com.redtv.tv.feature.search

import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.redtv.tv.core.data.VideoBriefDto
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class SearchScreenComposeTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun idleStateExplainsLocalSearchAndKeepsExplicitSubmitVisible() {
        composeRule.setContent {
            SearchContent(
                state = SearchUiState(),
                onQueryChanged = {}, onSubmit = {}, onRetry = {}, onVideoClick = {}, onBack = {}
            )
        }
        composeRule.onNodeWithTag("search-query").assertIsDisplayed()
        composeRule.onNodeWithTag("search-submit").assertIsDisplayed()
        composeRule.onNodeWithText("输入片名，搜索本地片库").assertIsDisplayed()
    }

    @Test fun typingDoesNotSubmitAndImeSearchShowsEmptyState() {
        var submitted: String? = null
        composeRule.setContent {
            var state by remember { mutableStateOf(SearchUiState()) }
            SearchContent(
                state = state,
                onQueryChanged = { state = state.copy(query = it) },
                onSubmit = {
                    submitted = state.query
                    state = state.copy(submittedQuery = state.query, status = SearchStatus.Empty)
                },
                onRetry = {}, onVideoClick = {}, onBack = {}
            )
        }
        composeRule.onNodeWithTag("search-query").performClick().performTextInput("测试片名")
        composeRule.onNodeWithTag("search-empty").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(null, submitted) }
        composeRule.onNodeWithTag("search-query").performImeAction()
        composeRule.onNodeWithTag("search-empty").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals("测试片名", submitted) }
    }

    @Test fun errorRetryAndSubmitNameTheirOwnQueriesWhileKeepingTheDraft() {
        var state by mutableStateOf(SearchUiState(" 乙 ", "甲", SearchStatus.Error))
        composeRule.setContent {
            SearchContent(
                state = state, onQueryChanged = {},
                onSubmit = { state = state.copy(submittedQuery = state.query.trim(), status = SearchStatus.Empty) },
                onRetry = { state = state.copy(status = SearchStatus.Loading) },
                onVideoClick = {}, onBack = {}
            )
        }
        composeRule.onNodeWithText("搜索“甲”失败，请重试").assertIsDisplayed()
        composeRule.onNodeWithText("搜索“乙”").assertIsDisplayed()
        composeRule.onNodeWithText("重试“甲”").performClick()
        composeRule.onNodeWithText("正在搜索“甲”…").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(" 乙 ", state.query) }
        composeRule.onNodeWithText("搜索“乙”").performClick()
        composeRule.onNodeWithText("没有找到与“乙”匹配的影片").assertIsDisplayed()
        composeRule.onNodeWithText("搜索").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(" 乙 ", state.query) }
    }

    @Test fun errorCanBeRetriedAndResultClickPassesVideoId() {
        var openedVideoId: Long? = null
        composeRule.setContent {
            var state by remember {
                mutableStateOf(SearchUiState(query = "测试", submittedQuery = "测试", status = SearchStatus.Error))
            }
            SearchContent(
                state = state,
                onQueryChanged = {}, onSubmit = {},
                onRetry = { state = resultState(cardIds = listOf(7)) },
                onVideoClick = { openedVideoId = it }, onBack = {}
            )
        }
        composeRule.onNodeWithTag("search-error").assertIsDisplayed()
        composeRule.onNodeWithText("SQLException: locked").assertDoesNotExist()
        composeRule.onNodeWithTag("search-retry").performClick()
        composeRule.onNodeWithTag("search-error").assertDoesNotExist()
        composeRule.onNodeWithTag("search-result-7").performClick()
        composeRule.runOnIdle { assertEquals(7L, openedVideoId) }
    }

    @Test fun dpadMovesFromQueryThroughSubmitToResultsAndBack() {
        composeRule.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            var state by remember { mutableStateOf(SearchUiState(query = "测试")) }
            SearchContent(
                state = state,
                onQueryChanged = {},
                onSubmit = { state = resultState() },
                onRetry = {}, onVideoClick = {}, onBack = {},
            )
        }

        recordFocus("dpad", "search-query", "initial")
        press("search-query", Key.DirectionDown)
        recordFocus("dpad", "search-submit", "form")
        press("search-submit", Key.DirectionDown)
        composeRule.onNodeWithTag("search-submit").assertIsFocused()
        press("search-submit", Key.DirectionCenter)
        composeRule.onNodeWithTag("search-result-1").assertIsDisplayed()
        composeRule.onNodeWithTag("search-submit").assertIsFocused()
        press("search-submit", Key.DirectionDown)
        recordFocus("dpad", "search-result-1", "first")
        for (id in 1..5) press("search-result-$id", Key.DirectionRight)
        composeRule.onNodeWithTag("search-result-6").assertIsFocused()
        press("search-result-6", Key.DirectionUp)
        recordFocus("dpad", "search-submit", "return-form")
        press("search-submit", Key.DirectionUp)
        composeRule.onNodeWithTag("search-query").assertIsFocused()
    }

    @Test fun editingDraftKeepsTheSubmittedResultsOnScreen() {
        composeRule.setContent {
            var state by remember { mutableStateOf(resultState(hasMore = true)) }
            SearchContent(
                state = state,
                onQueryChanged = { state = state.copy(query = it) },
                onSubmit = {}, onRetry = {}, onVideoClick = {}, onBack = {},
            )
        }

        composeRule.onNodeWithTag("search-query").performClick().performTextInput("其他")
        composeRule.onNodeWithText("搜索结果：测试").assertIsDisplayed()
        composeRule.onNodeWithTag("search-result-1").assertIsDisplayed()
        composeRule.onNodeWithText("结果过多，当前显示前120部，请缩小关键词").assertIsDisplayed()
    }

    @Test fun returningFromDetailRestoresTheDeepResultWithTheSavedGridPosition() {
        setNavigationFixture()
        val deepCard = "search-result-43"
        composeRule.onNodeWithTag(deepCard).assertDoesNotExist()
        composeRule.onNodeWithTag("search-results").performScrollToIndex(42)
        composeRule.onNodeWithTag(deepCard).assertIsDisplayed()
        val savedScroll = gridScroll()

        composeRule.onNodeWithTag(deepCard).performClick()
        composeRule.onNodeWithText("假详情 43").assertIsDisplayed()
        composeRule.onNodeWithTag("fixture-detail-back").performClick()

        composeRule.onNodeWithText("测试").assertIsDisplayed()
        composeRule.onNodeWithText("搜索结果：测试").assertIsDisplayed()
        recordFocus("return-detail", deepCard, "restored")
        assertEquals(savedScroll, gridScroll(), 0.01f)
    }

    @Test fun aMissingSavedCardFallsBackToTheFirstResult() {
        setNavigationFixture(removeOpenedCard = true)
        val deepCard = "search-result-43"
        composeRule.onNodeWithTag("search-results").performScrollToIndex(42)
        composeRule.onNodeWithTag(deepCard).performClick()
        composeRule.onNodeWithTag("fixture-detail-back").performClick()

        recordFocus("missing-detail-result", "search-result-1", "restored")
        composeRule.onNodeWithTag(deepCard).assertDoesNotExist()
    }

    private fun setNavigationFixture(removeOpenedCard: Boolean = false) {
        composeRule.setContent {
            val inputMode = LocalInputModeManager.current
            SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
            val nav = rememberNavController()
            var state by remember { mutableStateOf(resultState(cardIds = (1L..72L).toList())) }
            var lastFocusedId by remember { mutableStateOf<Long?>(null) }
            NavHost(nav, startDestination = "fixture-search") {
                composable("fixture-search") {
                    SearchContent(
                        state = state,
                        onQueryChanged = {}, onSubmit = {}, onRetry = {},
                        onVideoClick = { id ->
                            lastFocusedId = id
                            nav.navigate("fixture-detail/$id")
                        },
                        onBack = { nav.popBackStack() },
                        lastFocusedVideoId = lastFocusedId,
                        onResultFocused = { lastFocusedId = it },
                    )
                }
                composable(
                    route = "fixture-detail/{id}",
                    arguments = listOf(navArgument("id") { type = NavType.LongType }),
                ) { detail ->
                    val id = checkNotNull(detail.arguments).getLong("id")
                    Text(
                        text = "假详情 $id",
                        modifier = androidx.compose.ui.Modifier
                            .testTag("fixture-detail-back")
                            .clickable {
                                if (removeOpenedCard) state = state.copy(items = state.items.filter { it.id != id })
                                nav.popBackStack()
                            },
                    )
                }
            }
        }
    }

    private fun resultState(cardIds: List<Long> = (1L..8L).toList(), hasMore: Boolean = false) = SearchUiState(
        query = "测试",
        submittedQuery = "测试",
        status = SearchStatus.Results,
        items = cardIds.map { VideoBriefDto(id = it, title = "测试片 $it") },
        hasMore = hasMore,
    )

    private fun press(tag: String, key: Key) {
        composeRule.onNodeWithTag(tag).performKeyInput { pressKey(key) }
    }

    private fun gridScroll(): Float =
        composeRule.onNodeWithTag("search-results").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun recordFocus(case: String, target: String, step: String) {
        composeRule.onNodeWithTag(target).assertIsFocused()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val round = InstrumentationRegistry.getArguments().getString("evidenceRound") ?: "local"
        val timestamp = System.currentTimeMillis()
        val directory = checkNotNull(instrumentation.targetContext.getExternalFilesDir("search-evidence"))
        val file = File(directory, "$round-$case-$step-$timestamp.png")
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        @Suppress("DEPRECATION")
        val version = instrumentation.targetContext.packageManager
            .getPackageInfo(instrumentation.targetContext.packageName, 0).versionCode
        Log.i(
            "SearchAcceptance",
            "case=$case target=$target landed=true round=$round version=$version model=${Build.MODEL} timestamp=$timestamp"
        )
    }
}
