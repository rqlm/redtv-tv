package com.redtv.tv.feature.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.LibraryBackup
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.di.FakeAppNoticer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * M3：设置面板渲染 + Rail 切换交互回归。
 *
 * 用设备上的真实仓库/备份实例驱动（预置片库随包），不再 mock 仓库：
 * mockk 的设备端实现要自附加 JVMTI agent，本机 emulator-5554 实测
 * `Native-bridge agents unsupported: libmockkjvmtiagent.so`，整个测试类初始化即失败。
 * 本测试只读：切 Rail、看面板渲染，不触发导出/恢复等写操作。
 */
@RunWith(AndroidJUnit4::class)
class SettingsScreenComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildViewModel(): SettingsViewModel {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return SettingsViewModel(
            repository = LocalRepository(context),
            backup = LibraryBackup(context),
            noticed = FakeAppNoticer(ready = true)
        )
    }

    @Test
    fun lateBackupNoticeKeepsFinishedPanelSelected() {
        val vm = buildViewModel()
        composeRule.setContent {
            SettingsScreen(onBack = {}, onVideoClick = {}, viewModel = vm)
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("已看完").fetchSemanticsNodes().isNotEmpty()
        }
        val rail = composeRule.onAllNodesWithText("已看完")[0]
        rail.performSemanticsAction(SemanticsActions.RequestFocus)
        rail.assertIsFocused()
        composeRule.runOnIdle { vm.acknowledgeRecovery() }
        composeRule.waitForIdle()
        rail.assertIsFocused()
        composeRule.onAllNodesWithText("已看完")[1].assertExists()
        composeRule.onNodeWithText("重新扫描存储设备").assertDoesNotExist()
    }

    @Test
    fun diagnosticsRequireExplicitActivationAndCloseOnLeavingAbout() {
        val vm = buildViewModel()
        composeRule.setContent { SettingsScreen(onBack = {}, onVideoClick = {}, viewModel = vm) }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("关于").fetchSemanticsNodes().isNotEmpty()
        }
        val about = composeRule.onAllNodesWithText("关于")[0]
        about.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.onNodeWithText("应用名称").assertExists()
        composeRule.onNodeWithText("最近崩溃记录").assertDoesNotExist()
        about.performClick()
        composeRule.onNodeWithText("诊断快照（最近 12 条）").assertExists()
        composeRule.onNodeWithText("最近崩溃记录").assertExists()
        composeRule.onAllNodesWithText("已看完")[0].performSemanticsAction(SemanticsActions.RequestFocus)
        about.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.onNodeWithText("最近崩溃记录").assertDoesNotExist()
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
        composeRule.onAllNodesWithText("影视接口")[0].assertExists()

        // 点击 Rail 项切换右栏面板，验证交互链路不崩溃（同文案在面板标题里也有一份，取第一个）
        composeRule.onAllNodesWithText("影视接口")[0].performClick()
        composeRule.waitForIdle()

        // 再切一项，验证多面板切换
        composeRule.onAllNodesWithText("已看完")[0].performClick()
        composeRule.waitForIdle()
    }
}
