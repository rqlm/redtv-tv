package com.redtv.tv.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.redtv.tv.core.data.BlockedItemDto
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewSectionsComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun staleItemsAreReadOnlyAndPagingNeverReleases() {
        val card = BlockedItemDto(videoId = 1, title = "测试记录", sourceName = "测试源")
        val stale = ReviewUiState(
            blockedRead = SectionRead.STALE, blocked = listOf(card), blockedTotal = 51, hasOlderBlocked = true
        )
        val state = mutableStateOf(stale)
        var releases = 0
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                BlockedSection(
                    state.value,
                    onRetry = { state.value = stale.copy(blockedRead = SectionRead.READY) },
                    onOlder = { state.value = state.value.copy(blockedPage = 2, hasOlderBlocked = false) },
                    onNewer = { state.value = state.value.copy(blockedPage = 1, hasOlderBlocked = true) },
                    onRelease = { releases++ }
                )
            }
        }
        compose.onNodeWithText("测试记录").assertExists()
        compose.onNodeWithText("放行这一部", substring = true).assertDoesNotExist()
        compose.onNodeWithText("暂无拦停条目。").assertDoesNotExist()
        compose.onNodeWithText("重新读取拦停列表").performScrollTo().performClick()
        compose.onNodeWithText("没有线路", substring = true).assertExists()
        compose.onNodeWithText("查看更早").performScrollTo().performClick()
        compose.onNodeWithText("查看更早").assertDoesNotExist()
        compose.onNodeWithText("返回较新一页").performScrollTo().performClick()
        compose.onNodeWithText("查看更早").assertExists()
        compose.runOnIdle { assertEquals(0, releases) }
    }

    @Test
    fun releaseInTheMiddleKeepsFocusAndCannotBeSubmittedAgain() {
        val rows = (1L..25L).map { BlockedItemDto(videoId = it, title = "拦停测试 $it") }
        val before = ReviewUiState(
            blockedRead = SectionRead.READY, blocked = rows, blockedTotal = rows.size
        )
        val state = mutableStateOf(before)
        val writes = mutableListOf<Long>()
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                BlockedSection(state.value, {}, {}, {}) { writes += it.videoId }
            }
        }
        val actions = compose.onAllNodesWithText("放行这一部", substring = true)
        actions[12].performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        actions[12].assertIsFocused().performClick()
        compose.runOnIdle { state.value = before.copy(releasingId = 13) }
        compose.onNodeWithText("正在放行…").assertIsFocused()
        compose.runOnIdle {
            state.value = before.copy(
                blocked = rows - rows[12], blockedTotal = 24,
                releaseResult = ReviewResult(rows[12], 12, "已放行测试 13")
            )
        }
        compose.onNodeWithText("已放行测试 13", substring = true).assertIsFocused().performClick()
        actions[12].assertIsFocused().performClick()
        compose.runOnIdle { assertEquals(listOf(13L, 14L), writes) }
    }

    @Test
    fun lateNoticeDoesNotScrollAwayFromTheCurrentRow() {
        val notice = mutableStateOf<String?>(null)
        val scroll = androidx.compose.foundation.ScrollState(0)
        compose.setContent {
            Column(Modifier.verticalScroll(scroll)) {
                repeat(50) { SettingActionRow("测试行 $it", {}) }
                NoticeLine(notice.value)
            }
        }
        compose.onNodeWithText("测试行 24").performScrollTo()
        val before = compose.runOnIdle { scroll.value }
        compose.runOnIdle { notice.value = "操作完成" }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(before, scroll.value) }
    }

    @Test
    fun retryOnlyTargetsFailedSection() {
        var retried = 0
        compose.setContent {
            Column {
                ReadStatus("待查数", SectionRead.LOADING) { error("still loading") }
                ReadStatus("待查队列", SectionRead.FAILED) { retried++ }
                ReadStatus("拦停列表", SectionRead.READY) { error("already loaded") }
            }
        }
        compose.onNodeWithText("正在读取待查数…").assertExists()
        compose.onNodeWithText("重新读取拦停列表").assertDoesNotExist()
        compose.onNodeWithText("重新读取待查队列").performClick()
        compose.runOnIdle { assertEquals(1, retried) }
    }
}
