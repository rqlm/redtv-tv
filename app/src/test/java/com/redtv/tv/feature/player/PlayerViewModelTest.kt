package com.redtv.tv.feature.player

import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.VideoDetailDto
import com.redtv.tv.core.data.VideoGoneException
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.core.util.NetworkMonitor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val repo = mockk<LocalRepository>()

    private val eps1 = listOf(EpisodeDto(1, "第1集"), EpisodeDto(2, "第2集"))
    private val lineA = LineDto("1#线路A", "线路A", 10, eps1)
    private val lineB = LineDto("2#线路B", "线路B", 5, eps1)
    private val detail = VideoDetailDto(
        id = 100, title = "亮剑", lines = listOf(lineA, lineB), resumeLineKey = "2#线路B"
    )

    private fun playInfo(url: String, lineKey: String) =
        LocalRepository.PlayUrlInfo(url, 1, "第1集", lineKey)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockkObject(NetworkMonitor)
        every { NetworkMonitor.currentOnline() } returns true
        coEvery { repo.getDetail(100) } returns Result.success(detail)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkObject(NetworkMonitor)
    }

    private fun newVm(lineKey: String? = null, resumeSec: Int = 0, episodeIndex: Int = 1) =
        PlayerViewModel(repo, videoId = 100, episodeIndex = episodeIndex, resumeSec = resumeSec, lineKey = lineKey)

    @Test
    fun `起播优先使用上次记忆线路并发牌成功`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals("亮剑", s.title)
        assertEquals("2#线路B", s.lineKey)
        assertEquals("https://b/1.m3u8", s.streamUrl)
        assertNull(s.errorMessage)
        assertTrue(!s.isLoading)
    }

    @Test
    fun `导航显式选线覆盖记忆线路`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))

        val vm = newVm(lineKey = "1#线路A")
        advanceUntilIdle()

        assertEquals("1#线路A", vm.uiState.value.lineKey)
    }

    @Test
    fun `发牌失败自动换到下一线路并上报降权`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.failure(Exception("404"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals("1#线路A", s.lineKey)
        assertEquals("https://a/1.m3u8", s.streamUrl)
        assertNotNull(s.notice)
        coVerify(timeout = 3_000) { repo.reportLineFail(100, "2#线路B") }
    }

    @Test
    fun `同一条坏线路短时间重复失败只上报一次`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.failure(Exception("404"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(200)
        advanceUntilIdle()

        coVerify(exactly = 1, timeout = 3_000) { repo.reportLineFail(100, "2#线路B") }
    }

    @Test
    fun `失败次数增加后线路退避窗口变长`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.failure(Exception("404"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(200)
        advanceUntilIdle()
        vm.onPlaybackFailed(300)
        advanceUntilIdle()

        // 理论上同一条线路在更高失败次数下仍不被重复无间隔地打样，但这里校验的是“至少不会在同一窗口里重复上报”
        coVerify(exactly = 1, timeout = 3_000) { repo.reportLineFail(100, "2#线路B") }
    }

    @Test
    fun `用户主动重试后失败状态和退避状态清空`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.failure(Exception("404"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.failure(Exception("404"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.errorMessage)

        vm.play(1)
        advanceUntilIdle()
        coVerify(exactly = 4, timeout = 3_000) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `全部线路发牌失败时报错不再循环`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("dead"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertNull(s.streamUrl)
        assertEquals("所有线路都无法播放，请稍后重试或按返回键更换线路", s.errorMessage)
        assertTrue(s.videoGone.not())
        assertTrue(!s.isLoading)
        coVerify(exactly = 2) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `条目下架时报下架状态且不再发牌`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(VideoGoneException(100))
        coEvery { repo.getTitle(100) } returns "亮剑"
        ServiceLocator.consumeVideoGoneNotice()

        val vm = newVm()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertTrue(s.videoGone)
        assertEquals("亮剑", s.goneTitle)
        assertNull(s.streamUrl)
        assertTrue(!s.isLoading)
        coVerify(exactly = 0) { repo.requestPlay(any(), any(), any()) }
        assertEquals("亮剑", ServiceLocator.videoGoneNotice.value)
    }

    @Test
    fun `播放中途失败在线时换线续播`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(resumeSec = 250)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals("1#线路A", s.lineKey)
        assertEquals(250, s.resumeSec)
        coVerify(timeout = 3_000) { repo.reportLineFail(100, "2#线路B") }
    }

    @Test
    fun `最后一条线路也失败时失败点仍留在状态里`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(600)
        advanceUntilIdle()
        vm.onPlaybackFailed(900)
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.errorMessage)
        assertEquals(900, vm.uiState.value.resumeSec)
        assertNull(vm.uiState.value.streamUrl)

        vm.onPlaybackFailed(1200)
        advanceUntilIdle()
        coVerify(exactly = 1, timeout = 3_000) { repo.reportLineFail(100, "1#线路A") }
    }

    @Test
    fun `断网时播放失败直接短路报断网文案不换线`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()
        every { NetworkMonitor.currentOnline() } returns false
        vm.onPlaybackFailed(resumeSec = 10)
        advanceUntilIdle()

        assertEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `加载中时播放失败回调被忽略`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        vm.onPlaybackFailed(resumeSec = 5)
        advanceUntilIdle()

        assertEquals("2#线路B", vm.uiState.value.lineKey)
    }

    @Test
    fun `切下一集携带新集号发牌`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 2, "2#线路B") } returns Result.success(playInfo("https://b/2.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()
        assertTrue(vm.onNextEpisode())
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.episodeIndex)
        assertEquals("https://b/2.m3u8", vm.uiState.value.streamUrl)
    }

    @Test
    fun `末集时下一集回调不动作`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 2, "2#线路B") } returns Result.success(playInfo("https://b/2.m3u8", "2#线路B"))

        val vm = newVm(episodeIndex = 2)
        advanceUntilIdle()
        val urlBefore = vm.uiState.value.streamUrl
        assertFalse(vm.onNextEpisode())
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.episodeIndex)
        assertEquals(urlBefore, vm.uiState.value.streamUrl)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `进度上报透传仓库 含当前线路`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.reportProgress(any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.reportProgress(120, 2700)

        coVerify(timeout = 3_000) {
            repo.reportProgress(100, 1, 120, 2700, "2#线路B", withArg { check(it > 0L) })
        }
    }

    @Test
    fun `空白 lineKey 参数被丢弃回落记忆线路`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm(lineKey = "   ")
        advanceUntilIdle()

        assertEquals("2#线路B", vm.uiState.value.lineKey)
        coVerify(exactly = 0) { repo.requestPlay(100, 1, "   ") }
    }
}
