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
    fun `播放中途失败在线时换线续播并保留失败点`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(250)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals("1#线路A", s.lineKey)
        assertEquals(250, s.resumeSec)
        coVerify(timeout = 3_000) { repo.reportLineFail(100, "2#线路B") }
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
}
