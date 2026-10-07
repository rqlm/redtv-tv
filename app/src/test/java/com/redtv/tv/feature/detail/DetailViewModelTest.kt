package com.redtv.tv.feature.detail

import com.redtv.tv.MainDispatcherRule
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineCandidateDto
import com.redtv.tv.core.data.LineDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.VideoDetailDto
import com.redtv.tv.core.data.VideoGoneException
import com.redtv.tv.core.data.WatchResumeDto
import com.redtv.tv.core.player.LineSpeedTester
import com.redtv.tv.core.player.SpeedSample
import io.mockk.coEvery
import io.mockk.coVerify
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

    /** 测速器逐个用例自带，默认不进测速分支 */
    private val tester = mockk<LineSpeedTester>()

    @Before
    fun setup() {
        coEvery { repo.getDetail(7) } returns Result.success(detail)
        coEvery { repo.shouldSpeedTest(any(), any()) } returns false
    }

    /** 打开测速分支：候选线路按当前 lines 造，测速结果由调用方给 */
    private fun stubSpeedTest(samples: List<SpeedSample>) {
        coEvery { repo.shouldSpeedTest(any(), any()) } returns true
        coEvery { repo.getLineCandidates(7) } returns Result.success(
            lines.map { LineCandidateDto(it.lineKey, "http://x/${it.lineKey}") }
        )
        coEvery { tester.measure(any()) } returns samples
        coEvery { repo.applySpeedResult(any(), any(), any()) } returns Result.success(Unit)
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

    @Test
    fun `返回详情页时补读续播点且不动已选线路`() = runTest(testDispatcher) {
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(3, 1200, "2#线路B"))
        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()
        assertNull(vm.uiState.value.detail?.resumeEpisodeIndex)

        vm.onLineSelected(1)
        vm.refreshProgress()
        advanceUntilIdle()

        val d = vm.uiState.value.detail!!
        assertEquals(3, d.resumeEpisodeIndex)
        assertEquals(1200, d.resumePositionSec)
        assertEquals("2#线路B", d.resumeLineKey)
        // 只贴进度：线路仍是用户手选的那条，剧集一条不少，也不该闪一次 loading
        assertEquals(1, vm.uiState.value.selectedLineIndex)
        assertEquals(lines, d.lines)
        assertTrue(vm.uiState.value.isLoading.not())
    }

    @Test
    fun `续播点读取失败时保留上一次显示`() = runTest(testDispatcher) {
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(2, 300, null))
        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()
        vm.refreshProgress()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.detail?.resumeEpisodeIndex)

        coEvery { repo.getResumePoint(7) } returns Result.failure(Exception("db busy"))
        vm.refreshProgress()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.detail?.resumeEpisodeIndex)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `详情尚未加载时刷新不发多余查询`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7)
        vm.refreshProgress()
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.getResumePoint(7) }
    }

    @Test
    fun `条目下架时转成下架状态而非死路报错`() = runTest(testDispatcher) {
        ServiceLocator.consumeVideoGoneNotice()
        coEvery { repo.getDetail(7) } returns Result.failure(VideoGoneException(7))
        coEvery { repo.getTitle(7) } returns "潜伏"

        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertTrue(s.videoGone)
        assertEquals("潜伏", s.goneTitle)
        assertTrue(s.isLoading.not())
        // 墓碑是永久的，不能再走 errorMessage：那条UI摆的是"重新加载"按钮，按下去永远不可能成功
        assertNull(s.errorMessage)
        assertEquals("潜伏", ServiceLocator.videoGoneNotice.value)
    }

    @Test
    fun `下架条目查不到片名时仍标为下架`() = runTest(testDispatcher) {
        ServiceLocator.consumeVideoGoneNotice()
        coEvery { repo.getDetail(7) } returns Result.failure(VideoGoneException(7))
        coEvery { repo.getTitle(7) } returns null

        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.videoGone)
        assertNull(vm.uiState.value.goneTitle)
        // 空串是"没片名也要给个说法"，与 null（无提示）区分开
        assertEquals("", ServiceLocator.videoGoneNotice.value)
    }

    @Test
    fun `真正的读库失败仍按错误页处理`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.failure(Exception("db locked"))

        val vm = DetailViewModel(repo, 7)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.videoGone.not())
        assertEquals("db locked", vm.uiState.value.errorMessage)
    }

    @Test
    fun `进详情页测速：最快那条写最高权重并占默认选中`() = runTest(testDispatcher) {
        val samples = listOf(
            SpeedSample("1#线路A", 100_000, 1000),
            SpeedSample("2#线路B", 0, 50),
            SpeedSample("3#线路C", 200_000, 1000)
        )
        stubSpeedTest(samples)

        val vm = DetailViewModel(repo, 7, tester)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.applySpeedResult(
                7,
                mapOf("3#线路C" to 100, "1#线路A" to 90, "2#线路B" to -50),
                any()
            )
        }
        assertEquals(2, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `上次播过的那条永久优先：测速只改权重不抢选中`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "2#线路B"))
        stubSpeedTest(
            listOf(
                SpeedSample("1#线路A", 100_000, 1000),
                SpeedSample("2#线路B", 150_000, 1000),
                SpeedSample("3#线路C", 500_000, 1000)
            )
        )

        val vm = DetailViewModel(repo, 7, tester)
        advanceUntilIdle()

        // 测速赢家是线路C，但用户上次播的是线路B——那一页不许被抢走，权重照样写进库
        coVerify(exactly = 1) { repo.applySpeedResult(7, any(), any()) }
        assertEquals(1, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `测速期间用户手选：结果回来也不抢`() = runTest(testDispatcher) {
        val samples = listOf(
            SpeedSample("1#线路A", 100_000, 1000),
            SpeedSample("2#线路B", 150_000, 1000),
            SpeedSample("3#线路C", 500_000, 1000)
        )
        stubSpeedTest(samples)
        lateinit var vm: DetailViewModel
        coEvery { tester.measure(any()) } coAnswers {
            vm.onLineSelected(0)
            samples
        }

        vm = DetailViewModel(repo, 7, tester)
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.applySpeedResult(7, any(), any()) }
        assertEquals(0, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `一条都没拉通时保持原选中`() = runTest(testDispatcher) {
        stubSpeedTest(
            listOf(
                SpeedSample("1#线路A", 0, 3000),
                SpeedSample("2#线路B", 0, 3000),
                SpeedSample("3#线路C", 0, 3000)
            )
        )

        val vm = DetailViewModel(repo, 7, tester)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.applySpeedResult(7, mapOf("1#线路A" to -50, "2#线路B" to -50, "3#线路C" to -50), any())
        }
        assertEquals(0, vm.uiState.value.selectedLineIndex)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `12小时内测过就不再打扰`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7, tester)
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.getLineCandidates(7) }
        coVerify(exactly = 0) { tester.measure(any()) }
        assertTrue(vm.uiState.value.isLoading.not())
    }

    @Test
    fun `只有一条线路时没得比不测速`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns
            Result.success(detail.copy(lines = listOf(lines.first())))

        DetailViewModel(repo, 7, tester)
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.shouldSpeedTest(any(), any()) }
    }
}
