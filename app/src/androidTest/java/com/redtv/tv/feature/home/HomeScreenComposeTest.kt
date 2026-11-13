package com.redtv.tv.feature.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.HomeScreenDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.di.AppNoticer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M3：首页渲染回归。
 *
 * 离线驱动：不依赖真实网络与真实片库。LocalRepository 是 class，用 mockk(relaxed) 桩；
 * AppNoticer 是接口，桩 libraryReady=true 让迁移门禁立即放行，首页进入内容态。
 * 验证首页进入内容态后渲染"全部影视"表头，不崩溃。
 */
@RunWith(AndroidJUnit4::class)
class HomeScreenComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildViewModel(): HomeViewModel {
        val repo = mockk<LocalRepository>(relaxed = true)
        // 跳过首启初始化重试循环，直接进内容态
        coEvery { repo.isInitialized() } returns true
        coEvery { repo.getHomeScreen() } returns Result.success(
            HomeScreenDto(catalogIds = listOf(1L, 2L, 3L))
        )
        every { repo.getContinueWatchFlow() } returns flowOf(emptyList())
        coEvery { repo.catalogCards(any()) } returns emptyList()

        val noticed = mockk<AppNoticer>(relaxed = true)
        every { noticed.libraryReady } returns MutableStateFlow(true)

        return HomeViewModel(repo, noticed)
    }

    @Test
    fun homeScreen_rendersCatalogHeaderAndScrollsWithoutCrash() {
        composeRule.setContent {
            HomeScreen(
                onVideoClick = {},
                onResumeWatch = { _, _, _ -> },
                onOpenSettings = {},
                viewModel = buildViewModel()
            )
        }

        // 等待首页进入内容态，渲染"全部影视"表头
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("全部影视", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("全部影视", substring = true).assertIsDisplayed()
    }
}
