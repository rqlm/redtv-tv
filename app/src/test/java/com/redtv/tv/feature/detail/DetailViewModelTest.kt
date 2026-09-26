package com.redtv.tv.feature.detail

import com.redtv.tv.MainDispatcherRule
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.VideoDetailDto
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainRule = MainDispatcherRule(testDispatcher)

    private val repo = mockk<LocalRepository>()

    private val eps = listOf(EpisodeDto(1, "第1集"))
    private val lines = listOf(
        LineDto("1#线路A", "线路A", 10, eps),
        LineDto("2#线路B", "线路B", 5, eps),
        LineDto("3#线路C", "线路C", 0, eps)
    )
    private val detail = VideoDetailDto(id = 7, title = "潜伏", lines = lines)

    @Before
    fun setup() {
        coEvery { repo.getDetail(7) } returns Result.success(detail)
    }

    @Test
    fun `首次加载默认选中上次播放过的线路`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "2#线路B"))

        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.selectedLineIndex)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `记忆线路已消失时保持默认首条`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "9#已下架"))

        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()

        assertEquals(0, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `用户手选线路后重试不清零`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "1#线路A"))
        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.selectedLineIndex)

        vm.onLineSelected(2)
        vm.loadDetail()
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `加载失败显示异常信息且可恢复`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.failure(Exception("no such video"))

        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()
        assertEquals("no such video", vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.isLoading.not())

        coEvery { repo.getDetail(7) } returns Result.success(detail)
        vm.loadDetail()
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMessage)
        assertNotNull(vm.uiState.value.detail)
    }
}
