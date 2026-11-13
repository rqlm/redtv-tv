package com.redtv.tv.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.LibraryBackup
import com.redtv.tv.core.data.StorageDto
import com.redtv.tv.core.di.AppNoticer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M3：设置面板渲染 + Rail 切换交互回归。
 *
 * 离线驱动：LocalRepository / LibraryBackup 用 mockk(relaxed) 桩，
 * 各面板数据源桩为空列表，聚焦"渲染 + 点击切换不崩溃"，不依赖真实片库与备份。
 */
@RunWith(AndroidJUnit4::class)
class SettingsScreenComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildViewModel(): SettingsViewModel {
        val repo = mockk<LocalRepository>(relaxed = true)
        coEvery { repo.isInitialized() } returns true
        coEvery { repo.getSourceSites() } returns Result.success(emptyList())
        coEvery { repo.getFinishedWatch() } returns Result.success(emptyList())
        coEvery { repo.getStorageStats() } returns Result.success(mockk<StorageDto>(relaxed = true))
        coEvery { repo.countReviewPending() } returns Result.success(0)

        val backup = mockk<LibraryBackup>(relaxed = true)
        val noticed = mockk<AppNoticer>(relaxed = true)
        every { noticed.libraryReady } returns MutableStateFlow(true)

        return SettingsViewModel(repo, backup, noticed)
    }

    @Test
    fun settingsScreen_rendersRailAndSwitchesPanelWithoutCrash() {
        composeRule.setContent {
            SettingsScreen(onBack = {}, onVideoClick = {}, viewModel = buildViewModel())
        }

        // 等待左列 Rail 渲染
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("影视接口").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("影视接口").assertExists()

        // 点击 Rail 项切换右栏面板，验证交互链路不崩溃
        composeRule.onNodeWithText("影视接口").performClick()
        composeRule.waitForIdle()

        // 再切一项，验证多面板切换
        composeRule.onNodeWithText("已看完").performClick()
        composeRule.waitForIdle()
    }
}
