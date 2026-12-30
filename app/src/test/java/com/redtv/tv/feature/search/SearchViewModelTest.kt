package com.redtv.tv.feature.search

import com.redtv.tv.MainDispatcherRule
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.SearchPageDto
import com.redtv.tv.core.data.VideoBriefDto
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcher = MainDispatcherRule(dispatcher)

    private val repository = mockk<LocalRepository>()
    private val vm = SearchViewModel(repository)
    private val card = VideoBriefDto(id = 8, title = "潜伏", year = "2009", episodeCount = 30)

    @Test
    fun `输入保留原样 显式提交后再查询并显示结果`() = runTest(dispatcher) {
        val response = CompletableDeferred<SearchPageDto>()
        coEvery { repository.searchVideos("潜伏") } coAnswers { Result.success(response.await()) }

        assertEquals(SearchStatus.Idle, vm.uiState.value.status)
        assertNull(vm.lastFocusedVideoId)
        vm.onQueryChanged("  潜伏  ")
        runCurrent()
        assertEquals(SearchStatus.Idle, vm.uiState.value.status)
        assertEquals("  潜伏  ", vm.uiState.value.query)

        vm.submit()
        runCurrent()
        assertEquals(SearchStatus.Loading, vm.uiState.value.status)
        assertEquals("潜伏", vm.uiState.value.submittedQuery)

        vm.onQueryChanged("待提交的草稿")
        response.complete(SearchPageDto(listOf(card), true))
        runCurrent()
        assertEquals(
            SearchUiState("待提交的草稿", "潜伏", SearchStatus.Results, listOf(card), true),
            vm.uiState.value,
        )
    }

    @Test
    fun `提交相同搜索词会重新搜索并更新空结果`() = runTest(dispatcher) {
        coEvery { repository.searchVideos("潜伏") } returnsMany listOf(
            Result.success(SearchPageDto(listOf(card), true)),
            Result.success(SearchPageDto(emptyList(), false)),
        )

        vm.onQueryChanged("潜伏")
        vm.submit()
        runCurrent()
        assertEquals(SearchStatus.Results, vm.uiState.value.status)

        vm.submit()
        runCurrent()
        assertEquals(SearchUiState("潜伏", "潜伏", SearchStatus.Empty, emptyList(), false), vm.uiState.value)
    }

    @Test
    fun `重试仍查已提交词并保留编辑中的草稿`() = runTest(dispatcher) {
        coEvery { repository.searchVideos("潜伏") } returnsMany listOf(
            Result.failure(IllegalStateException("SQL fixture details")),
            Result.success(SearchPageDto(listOf(card), false)),
        )

        vm.onQueryChanged("潜伏")
        vm.submit()
        runCurrent()
        assertEquals(SearchUiState("潜伏", "潜伏", SearchStatus.Error, emptyList(), false), vm.uiState.value)
        assertFalse(vm.uiState.value.toString().contains("SQL fixture details"))

        vm.onQueryChanged("亮剑")
        vm.retry()
        runCurrent()
        assertEquals(SearchUiState("亮剑", "潜伏", SearchStatus.Results, listOf(card), false), vm.uiState.value)
    }

    @Test
    fun `按钮标出各自搜索词 首尾空白不算改词 草稿为空也能识别旧词`() = runTest(dispatcher) {
        coEvery { repository.searchVideos("甲") } returns Result.failure(IllegalStateException())
        coEvery { repository.searchVideos("乙") } returns Result.success(SearchPageDto(emptyList(), false))
        vm.onQueryChanged("  甲  ")
        vm.submit()
        runCurrent()
        assertNull(vm.uiState.value.retryLabelQuery)
        assertNull(vm.uiState.value.submitLabelQuery)
        vm.onQueryChanged("  ")
        assertEquals("甲", vm.uiState.value.retryLabelQuery)
        assertNull(vm.uiState.value.submitLabelQuery)
        vm.onQueryChanged(" 乙 ")
        assertEquals("乙", vm.uiState.value.submitLabelQuery)
        assertEquals("甲", vm.uiState.value.retryLabelQuery)
        vm.retry()
        runCurrent()
        assertEquals(" 乙 ", vm.uiState.value.query)
        assertEquals("甲", vm.uiState.value.submittedQuery)
        vm.submit()
        runCurrent()
        assertEquals(SearchUiState(" 乙 ", "乙", SearchStatus.Empty), vm.uiState.value)
        assertNull(vm.uiState.value.submitLabelQuery)
    }

    @Test
    fun `重试无已提交词时仍显示初始提示`() = runTest(dispatcher) {
        vm.onQueryChanged("未提交")
        vm.retry()
        runCurrent()

        assertEquals(SearchUiState("未提交", "", SearchStatus.Idle, emptyList(), false), vm.uiState.value)
    }

    @Test
    fun `提交空白取消当前搜索并回到提示`() = runTest(dispatcher) {
        var cancelled = false
        coEvery { repository.searchVideos("潜伏") } coAnswers {
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }

        vm.onQueryChanged("潜伏")
        vm.submit()
        runCurrent()
        assertEquals(SearchStatus.Loading, vm.uiState.value.status)

        vm.onQueryChanged(" \t")
        vm.submit()
        runCurrent()
        assertTrue(cancelled)
        assertEquals(SearchUiState(" \t", "", SearchStatus.Idle, emptyList(), false), vm.uiState.value)
    }

    @Test
    fun `旧请求取消后仍返回时不能覆盖新结果`() = runTest(dispatcher) {
        val finishOld = CompletableDeferred<Unit>()
        var oldReturned = false
        val newCard = VideoBriefDto(id = 9, title = "亮剑")
        coEvery { repository.searchVideos("潜伏") } coAnswers {
            withContext(NonCancellable) { finishOld.await() }
            oldReturned = true
            Result.success(SearchPageDto(listOf(card), true))
        }
        coEvery { repository.searchVideos("亮剑") } returns Result.success(SearchPageDto(listOf(newCard), false))

        vm.onQueryChanged("潜伏")
        vm.submit()
        runCurrent()
        vm.onQueryChanged("亮剑")
        vm.submit()
        runCurrent()
        assertEquals(listOf(newCard), vm.uiState.value.items)

        finishOld.complete(Unit)
        runCurrent()
        assertTrue(oldReturned)
        assertEquals(SearchUiState("亮剑", "亮剑", SearchStatus.Results, listOf(newCard), false), vm.uiState.value)
    }

    @Test
    fun `仓库取消不显示为搜索失败`() = runTest(dispatcher) {
        coEvery { repository.searchVideos("潜伏") } returns Result.failure(CancellationException("已取消"))
        vm.onQueryChanged("潜伏")
        vm.submit()
        runCurrent()

        assertFalse(vm.uiState.value.status == SearchStatus.Error)
    }

    @Test
    fun `编辑草稿时保留聚焦的卡片 另交新搜索词时复位`() = runTest(dispatcher) {
        coEvery { repository.searchVideos("潜伏") } returns Result.success(SearchPageDto(listOf(card), false))
        coEvery { repository.searchVideos("亮剑") } returns Result.success(SearchPageDto(emptyList(), false))

        vm.onQueryChanged("潜伏")
        vm.submit()
        runCurrent()
        vm.lastFocusedVideoId = card.id

        vm.onQueryChanged("亮剑")
        assertEquals(card.id, vm.lastFocusedVideoId)
        assertEquals(listOf(card), vm.uiState.value.items)
        vm.submit()
        runCurrent()

        assertNull(vm.lastFocusedVideoId)
    }
}
