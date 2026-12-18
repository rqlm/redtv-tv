package com.redtv.tv.feature.home

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.di.FakeAppNoticer
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 首页渲染 / 滚动 / 焦点回归。
 *
 * 用设备上真实的一份库（Room `createFromAsset` 预置片库）驱动，不再 mock 仓库：
 * mockk 的设备端实现要自附加 JVMTI agent，本机 emulator-5554 实测
 * `Native-bridge agents unsupported: libmockkjvmtiagent.so`，整个测试类初始化即失败。
 * 预置库让"有片可滚"成为确定性前提，读路径也不写库，测试之间互不影响。
 */
@RunWith(AndroidJUnit4::class)
class HomeScreenComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildViewModel(): HomeViewModel =
        HomeViewModel(
            LocalRepository(ApplicationProvider.getApplicationContext()),
            FakeAppNoticer(ready = true)
        )

    private fun setHomeScreen(viewModel: HomeViewModel, onOpenSettings: () -> Unit = {}) {
        composeRule.setContent {
            HomeScreen(
                onVideoClick = {},
                onResumeWatch = { _, _, _ -> },
                onOpenSettings = onOpenSettings,
                viewModel = viewModel
            )
        }
    }

    /**
     * 等首页离开加载态并渲染出页头（设置入口与标题同格）。
     *
     * 注意不能等「全部影视」：它是网格分区标题，在平板竖屏下位于轮播 + 两条横向栏之后，
     * 首帧不在视口内（LazyColumn 不组合屏外 item），等它只会超时。页头才是首帧可见的稳定锚点。
     */
    private fun awaitHomeReady(viewModel: HomeViewModel) {
        composeRule.waitUntil(timeoutMillis = 60_000) {
            viewModel.loadingState.value.isLoading.not() ||
                viewModel.uiState.value.errorMessage != null
        }
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText("设置").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun homeScreen_rendersHeaderWithoutCrash() {
        val viewModel = buildViewModel()
        setHomeScreen(viewModel)

        awaitHomeReady(viewModel)
        composeRule.onNodeWithText("设置").assertIsDisplayed()
    }

    @Test
    fun featuredBannerExplainsThatConfirmOpensDetails() {
        val viewModel = buildViewModel()
        setHomeScreen(viewModel)

        awaitHomeReady(viewModel)
        composeRule.onAllNodesWithText("按【确定】查看详情")[0].assertIsDisplayed()
    }

    /** 滚动用例 1：滚到网格深处后页头被回收，再滚回顶部能重新组合（拆行后虚拟化仍生效） */
    @Test
    fun homeScreen_deepScrollDisposesHeaderAndRestoresItOnReturn() {
        val viewModel = buildViewModel()
        setHomeScreen(viewModel)
        awaitHomeReady(viewModel)

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(40)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("设置").fetchSemanticsNodes().isEmpty()
        }

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("设置").fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** 滚动用例 2：滚过轮播后出现"回到顶部"，点击后按钮消失（回顶链路可执行） */
    @Test
    fun homeScreen_backToTopAppearsAfterScrollAndHidesAfterClick() {
        val viewModel = buildViewModel()
        setHomeScreen(viewModel)
        awaitHomeReady(viewModel)

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(40)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("回到顶部").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("回到顶部").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithText("回到顶部").fetchSemanticsNodes().isEmpty()
        }
    }

    /**
     * 焦点用例：页头设置入口必须是遥控器可达的聚焦点（暴露 RequestFocus 语义），点击回传设置回调。
     *
     * 这里断言"可聚焦契约"而不是真实抢焦后 `lastFocusedKey` 落地：本机 emulator-5554 触控模式下
     * 窗口焦点不交给测试 Activity，RequestFocus 与 D-pad 注入都不会产生焦点事件（实测两条路径均 10s 超时）。
     * 真实焦点落点的行为由 HomeRailFocus / HomeBackToTopFocus / HomeGrid 的 JVM 单测钉住。
     */
    @Test
    fun homeScreen_settingsChipIsFocusableAndRoutesClick() {
        val viewModel = buildViewModel()
        var opened = false
        setHomeScreen(viewModel, onOpenSettings = { opened = true })
        awaitHomeReady(viewModel)

        composeRule.onNodeWithText("设置").assert(
            SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus)
        )

        composeRule.onNodeWithText("设置").performClick()
        assertTrue("点击设置入口没有回调 onOpenSettings", opened)
    }

    /**
     * 从“最新入库”按【下】后，焦点应实际落到全部影视的首张卡。
     * 这条集成用例覆盖焦点事件、railDownModifier 和 FocusRequester 的接线，不只测落点计算。
     */
    @Test
    @OptIn(ExperimentalTestApi::class)
    fun homeScreen_downFromLatestMovesRealFocusToFirstCatalogCard() {
        val viewModel = buildViewModel().apply { resumeFocusDone = true }
        setHomeScreen(viewModel)
        awaitHomeReady(viewModel)

        val state = viewModel.uiState.value
        assertTrue("测试片库必须有最新入库卡片", state.latest.isNotEmpty())
        assertTrue("测试片库必须有网格卡片", state.catalogIds.isNotEmpty())
        val latest = state.latest.first()
        val latestKey = "latest-${latest.id}"
        val firstCatalogKey = "grid-${state.catalogIds.first()}"

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(
            HomeGrid.latestItemIndex(
                hasOfflineNotice = !state.isOnline,
                hasContinueWatch = state.continueWatch.isNotEmpty()
            )
        )
        val latestCard = composeRule.onNodeWithTag("home-latest-video-${latest.id}")
        latestCard.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            viewModel.lastFocusedKey == latestKey
        }
        latestCard.assertIsFocused()
        composeRule.onNodeWithText("当前焦点").assertIsDisplayed()

        latestCard.performKeyInput {
            pressKey(Key.DirectionDown)
        }

        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.lastFocusedKey == firstCatalogKey
        }
        latestCard.assertIsNotFocused()
        composeRule.onNodeWithText("当前焦点").assertIsDisplayed()
    }
}
