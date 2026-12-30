package com.redtv.tv.feature.player

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.CollectSchedulePort
import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.PlaybackPort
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
import io.mockk.verify
import java.net.SocketTimeoutException
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val repo = mockk<LocalRepository>()

    /** 下架提示走注入的 AppNoticer，不碰全局 ServiceLocator（M2 消全局态）。relaxed：未 stub 的成员返回默认值 */
    private val noticed = mockk<AppNoticer>(relaxed = true)

    /** 采集侧端口（AR-03）：VM 只管转发，测试不关心闸门实现 */
    private val playback = mockk<PlaybackPort>(relaxed = true)
    private val collectSchedule = mockk<CollectSchedulePort>(relaxed = true)

    private val eps1 = listOf(EpisodeDto(1, "第1集"), EpisodeDto(2, "第2集"))
    private val lineA = LineDto("1#线路A", "线路A", 10, eps1)
    private val lineB = LineDto("2#线路B", "线路B", 5, eps1)
    private val detail = VideoDetailDto(
        id = 100, title = "亮剑", lines = listOf(lineA, lineB), resumeLineKey = "2#线路B"
    )

    private fun playInfo(url: String, lineKey: String) =
        LocalRepository.PlayUrlInfo(url, 1, "第1集", lineKey)

    /** 详情没读到时的正确文案（T8）：要说清失败发生在"读详情"这一步 */
    private val detailFailMsg = "影片信息读取失败，请稍后重试或返回重新选片"

    /** 换线用尽那句（T8 之前的错位落点）：详情读取失败绝不能落到它上面 */
    private val allLinesDeadMsg = "本集所有线路暂时无法播放"

    /** 候选线路还活着、只是都没有这一集——与"全部判死"是两件事，文案要分开 */
    private val noOtherLineMsg = "本集暂无其他线路可播，请按返回键返回选集"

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
        PlayerViewModel(repo, videoId = 100, episodeIndex = episodeIndex, resumeSec = resumeSec, lineKey = lineKey, noticed = noticed, playback = playback, collectSchedule = collectSchedule)

    /** 起播预算必须用注入时钟：`app/build.gradle.kts:99` 开了 isReturnDefaultValues，
     *  JVM 里 SystemClock.elapsedRealtime() 恒返回 0——拿默认时钟的话这两个用例是假绿 */
    private fun newVmTimed(clock: () -> Long) =
        PlayerViewModel(repo, videoId = 100, episodeIndex = 1, resumeSec = 0, lineKey = null, clock = clock, noticed = noticed, playback = playback, collectSchedule = collectSchedule)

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
    fun `全部线路发牌失败时报错不再循环`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("dead"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertNull(s.streamUrl)
        // 必须是换线用尽那句（带"按返回键更换线路"的指引），不能被发牌失败的泛化文案覆盖掉
        assertEquals(allLinesDeadMsg, s.errorMessage)
        assertTrue(s.videoGone.not())
        assertTrue(!s.isLoading)
        coVerify(exactly = 2) { repo.requestPlay(any(), any(), any()) }
    }

    /** 中7: 播放地址协议校验——CMS 下发明文 http:// 时拒绝直连并切换到下一线路 */
    @Test
    fun `明文http播放地址被拒不落流并切到下一线路`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("http://plain/1.m3u8", "1#线路A"))
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm(lineKey = "1#线路A")
        advanceUntilIdle()

        val s = vm.uiState.value
        // 线路A 明文被拒、切到线路B，最终落线路B 的 https，不落明文流
        assertEquals("https://b/1.m3u8", s.streamUrl)
        assertEquals("2#线路B", s.lineKey)
        assertTrue(s.isLoading.not())
    }

    /** 中7: 所有线路都下发明文 http 时全部判死，报错不再循环 */
    @Test
    fun `所有线路都下发明文http时报错不再循环`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("http://a/1.m3u8", "1#线路A"))
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("http://b/1.m3u8", "2#线路B"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm(lineKey = "1#线路A")
        advanceUntilIdle()

        val s = vm.uiState.value
        assertNull(s.streamUrl)
        assertEquals("明文播放被拒绝,不应落任何流", allLinesDeadMsg, s.errorMessage)
        assertTrue(s.videoGone.not())
        assertTrue(!s.isLoading)
        coVerify(exactly = 2) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `条目下架时报下架状态且不再发牌`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(VideoGoneException(100))
        coEvery { repo.getTitle(100) } returns "亮剑"

        val vm = newVm()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertTrue(s.videoGone)
        assertEquals("亮剑", s.goneTitle)
        assertNull(s.streamUrl)
        assertTrue(!s.isLoading)
        // 下架条目逐条试线必然全败，一次都不该发牌
        coVerify(exactly = 0) { repo.requestPlay(any(), any(), any()) }
        verify { noticed.notifyVideoGone("亮剑") }
    }

    /**
     * T8：getDetail 非下架类失败原先被静默吞掉——空线路列表照样起播，
     * 一发牌就失败、换线候选为空，最后落一句"所有线路都无法播放"，把真正失败的那一步盖掉。
     */
    @Test
    fun `详情读取失败时报可见错误且一次都不发牌`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(Exception("db down"))
        // 全部留着桩：修前的错误路径要能干净地跑到断言上，而不是撞出 MockKException
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        val s = vm.uiState.value
        // ① 可见错误态（不是"空线路列表继续走播放"）
        assertEquals(detailFailMsg, s.errorMessage)
        // ② 不是换线用尽那句
        assertNotEquals(allLinesDeadMsg, s.errorMessage)
        assertTrue(s.videoGone.not())
        assertTrue(!s.isLoading)
        assertNull(s.streamUrl)
        assertTrue(s.lines.isEmpty())
        // ③ 一次都不发牌、一次都不降权上报
        coVerify(exactly = 0) { repo.requestPlay(any(), any(), any()) }
        // reportLineFail 走 reportScope 的真 IO 线程（r3 已裁定），advanceUntilIdle 排不到它；
        // 实测 mockk 对 exactly = 0 加了 timeout 也不会等（迟到的调用照样漏），
        // 所以本断言只证明"同步路径没发报"，不证明"稍后也不发"——已知口径限制
        coVerify(exactly = 0) { repo.reportLineFail(any(), any()) }
        // 失败首屏也只读一次详情：init 里"没读到就不起播"这条守卫挡掉重复读
        coVerify(exactly = 1) { repo.getDetail(100) }
    }

    /** 错误页【重试】只有一个入口 play()：详情没读到过就必须重读一次，否则重试永远对着空线路发牌 */
    @Test
    fun `详情读取失败后重试会重新取详情并正常起播`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returnsMany listOf(
            Result.failure(Exception("db down")), Result.success(detail)
        )
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        assertEquals(detailFailMsg, vm.uiState.value.errorMessage)
        // ④ 首屏一次都没发牌
        coVerify(exactly = 0) { repo.requestPlay(any(), any(), any()) }

        vm.play(1)   // 用户按【确定】/屏幕【重试】
        advanceUntilIdle()

        val s = vm.uiState.value
        coVerify(exactly = 2) { repo.getDetail(100) }
        assertEquals(2, s.lines.size)
        assertEquals("https://b/1.m3u8", s.streamUrl)
        assertNull(s.errorMessage)
        coVerify(exactly = 1) { repo.requestPlay(100, 1, "2#线路B") }
    }

    /** 断网仍要优先于异常类型（与 ERR-OVERLAY 既有口径一致），别把拔网线说成读详情失败 */
    @Test
    fun `断网时详情读取失败仍报断网文案且不发牌`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(SocketTimeoutException("offline"))
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)
        every { NetworkMonitor.currentOnline() } returns false

        val vm = newVm()
        advanceUntilIdle()

        assertEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        assertNotEquals(detailFailMsg, vm.uiState.value.errorMessage)
        coVerify(exactly = 0) { repo.requestPlay(any(), any(), any()) }
    }

    /** 导航显式带了 lineKey 时，原先发牌失败会走 switchToNextLine 的降权上报——那条线一次都没真试过播 */
    @Test
    fun `详情读取失败不对导航线路发降权上报`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(Exception("db down"))
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm(lineKey = "1#线路A")
        advanceUntilIdle()

        assertEquals(detailFailMsg, vm.uiState.value.errorMessage)
        coVerify(exactly = 0) { repo.requestPlay(any(), any(), any()) }
        // 同上：reportScope 走真 IO 线程，advanceUntilIdle 排不到，exactly = 0 也不等待；
        // 这条只证明同步路径没发报，不证明稍后不发（彻底覆盖要给 ViewModel 注入可测 dispatcher）
        coVerify(exactly = 0) { repo.reportLineFail(any(), any()) }
    }

    /**
     * 在线 + 网络类异常这一臂在 ViewModel 层原先零守卫：把 `classify` 换成「只分在线/离线」
     * （丢掉异常类型分类）全套用例仍绿，而在线超时会被说成"影片信息读取失败"。
     * 断网用例③命中的是 `!isOnline` 首臂，护不到这里，所以这条单独钉。
     */
    @Test
    fun `详情读取超时且在线时报网络超时文案而非读片失败文案`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(SocketTimeoutException("timeout"))
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        // @Before 默认在线：超时异常必须命中 ErrorClassifier 的 SocketTimeoutException 臂，而不是 fallback
        assertEquals("网络响应超时，请稍后重试", vm.uiState.value.errorMessage)
        assertNotEquals(detailFailMsg, vm.uiState.value.errorMessage)
        assertNotEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        coVerify(exactly = 0) { repo.requestPlay(any(), any(), any()) }
    }

    /**
     * 门控分支期间 errorMessage 不被清空（要等 playOnCurrentLine 才清），错误页判据正是它；
     * 【确定】无节流，连按会各自 launch 一个 fetchDetail ⇒ 重复补读 + 重复发牌。
     */
    @Test
    fun `详情没读到过时连按两次确定只补读一次详情只发一次牌`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returnsMany listOf(
            Result.failure(Exception("db down")), Result.success(detail)
        )
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        // 详情从没读到过（detailLoaded 仍为 false），错误页挂在屏上
        assertEquals(detailFailMsg, vm.uiState.value.errorMessage)

        // 用户连按两次【确定】：两次 play() 都在同一同步帧里发出去
        vm.play(1)
        vm.play(1)
        advanceUntilIdle()

        // init 一次 + 门控补读一次 = 2；重入守卫拆掉就是 3（第三次落在 returnsMany 末值上）
        coVerify(exactly = 2) { repo.getDetail(100) }
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
        assertEquals("https://b/1.m3u8", vm.uiState.value.streamUrl)
        assertNull(vm.uiState.value.errorMessage)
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
        vm.onPlaybackFailed(600)   // 线路B 挂，换到线路A
        advanceUntilIdle()
        vm.onPlaybackFailed(900)   // 线路A 也挂：已无候选线路，不会再走 playOnCurrentLine
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.errorMessage)
        // 修复前这里仍是 600：用户按"重试"就从十分钟前的位置重头播
        assertEquals(900, vm.uiState.value.resumeSec)
        // 判死到底时必须把流摘掉：留着它，弱网一缓过来就是"画面正常播 + 错误提示压在画面上"
        assertNull(vm.uiState.value.streamUrl)
        // 流已摘掉，看门狗再回调也不该重复烧线/重复上报
        vm.onPlaybackFailed(1200)
        advanceUntilIdle()
        coVerify(exactly = 1, timeout = 3_000) { repo.reportLineFail(100, "1#线路A") }
    }

    /**
     * BUG3：候选线路还活着、只是都没有这一集。
     * 设备库实测有 5 部 / 20 个 (片,集) 对属于"整部剧很多线路、但这一集只有一条线路有"，且全在尾部集数；
     * 那条线判死一次就会落进 `next == null`，原先一律报"所有线路都无法播放"，把方向指错（用户只能反复重试同一个死点）。
     */
    @Test
    fun `本集只有当前线路有时不报所有线路都无法播放`() = runTest(testDispatcher) {
        val epsA = listOf(EpisodeDto(1, "第1集"), EpisodeDto(2, "第2集"), EpisodeDto(3, "第3集"))
        val epsB = listOf(EpisodeDto(1, "第1集"), EpisodeDto(2, "第2集"))
        coEvery { repo.getDetail(100) } returns Result.success(
            VideoDetailDto(
                id = 100, title = "亮剑",
                lines = listOf(
                    LineDto("1#线路A", "线路A", 10, epsA),
                    LineDto("2#线路B", "线路B", 5, epsB)
                ),
                resumeLineKey = "1#线路A"
            )
        )
        coEvery { repo.requestPlay(100, 3, "1#线路A") } returns Result.success(playInfo("https://a/3.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm(episodeIndex = 3)
        advanceUntilIdle()
        assertEquals("https://a/3.m3u8", vm.uiState.value.streamUrl)

        vm.onPlaybackFailed(resumeSec = 30)   // 线路A 挂：线路B 没有第3集
        advanceUntilIdle()

        val s = vm.uiState.value
        assertNull(s.streamUrl)
        assertEquals(noOtherLineMsg, s.errorMessage)
        assertNotEquals(allLinesDeadMsg, s.errorMessage)
        // 线路B 本来就没有这一集，不该给它发牌，更不该拿它背"判死"的锅
        coVerify(exactly = 0) { repo.requestPlay(100, 3, "2#线路B") }
    }

    @Test
    fun `断网时播放失败直接短路报断网文案不换线`() = runTest(testDispatcher) {        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()
        every { NetworkMonitor.currentOnline() } returns false
        vm.onPlaybackFailed(resumeSec = 10)
        advanceUntilIdle()

        assertEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    /**
     * P-1：断网分支不走 playOnCurrentLine，失败点原先只在在线分支落地。
     * 用户等网络恢复后按【重试】，用的还是起播时那个续播点——断网点前的几分钟全白看。
     */
    @Test
    fun `断网时播放失败也要把失败点落成续播点`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()
        every { NetworkMonitor.currentOnline() } returns false
        vm.onPlaybackFailed(resumeSec = 321)
        advanceUntilIdle()

        assertEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        assertEquals(321, vm.uiState.value.resumeSec)
    }

    @Test
    fun `加载中时播放失败回调被忽略`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        // 不 advance：init 协程未跑，isLoading 仍为 true
        vm.onPlaybackFailed(resumeSec = 5)
        advanceUntilIdle()

        // 首个成功发牌后仍在原线路，未因忽略期回调换线
        assertEquals("2#线路B", vm.uiState.value.lineKey)
    }

    @Test
    fun `切下一集携带新集号发牌`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 2, "2#线路B") } returns Result.success(playInfo("https://b/2.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()
        assertEquals(EpisodeMove.MOVED, vm.onNextEpisode())
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.episodeIndex)
        assertEquals("https://b/2.m3u8", vm.uiState.value.streamUrl)
    }

    /**
     * P-2：切集/换线各自发一次 requestPlay，响应不保证按发出顺序回来。
     * 前一集（第2集）迟到的成功原先直接写进 streamUrl，而状态里已经是第3集——
     * 播放器放第2集，进度却全记到第3集头上。
     */
    @Test
    fun `连续切集时迟到的旧发牌响应不得覆盖新集的流`() = runTest(testDispatcher) {
        val eps3 = (1..3).map { EpisodeDto(it, "第${it}集") }
        coEvery { repo.getDetail(100) } returns Result.success(
            VideoDetailDto(
                id = 100, title = "亮剑",
                lines = listOf(LineDto("2#线路B", "线路B", 5, eps3)),
                resumeLineKey = "2#线路B"
            )
        )
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        val ep2 = CompletableDeferred<Result<LocalRepository.PlayUrlInfo>>()
        val ep3 = CompletableDeferred<Result<LocalRepository.PlayUrlInfo>>()
        coEvery { repo.requestPlay(100, 2, "2#线路B") } coAnswers { ep2.await() }
        coEvery { repo.requestPlay(100, 3, "2#线路B") } coAnswers { ep3.await() }

        val vm = newVm()
        advanceUntilIdle()

        vm.play(2)
        vm.play(3)
        advanceUntilIdle()   // 两个发牌请求都已挂起

        ep3.complete(Result.success(playInfo("https://b/3.m3u8", "2#线路B")))
        advanceUntilIdle()
        assertEquals("https://b/3.m3u8", vm.uiState.value.streamUrl)

        ep2.complete(Result.success(playInfo("https://b/2.m3u8", "2#线路B")))
        advanceUntilIdle()

        assertEquals(3, vm.uiState.value.episodeIndex)
        assertEquals("第3集已起播，不能被第2集的迟到响应顶掉", "https://b/3.m3u8", vm.uiState.value.streamUrl)
    }

    @Test
    fun `末集时下一集回调不动作`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 2, "2#线路B") } returns Result.success(playInfo("https://b/2.m3u8", "2#线路B"))

        val vm = newVm(episodeIndex = 2) // 已是末集(共2集)
        advanceUntilIdle()
        val urlBefore = vm.uiState.value.streamUrl
        assertEquals(EpisodeMove.EDGE, vm.onNextEpisode())
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.episodeIndex)
        assertEquals(urlBefore, vm.uiState.value.streamUrl)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    /**
     * DEF-QA-PREV-1：首集按【上】时 `onPrevEpisode()` 静默 no-op，屏幕上却照样弹「上一集」气泡。
     * 与 `onNextEpisode()` 的「已经是最后一集」口径对齐：返回 EDGE 由调用方改成「已经是第一集」。
     */
    @Test
    fun `首集时上一集回调不动作并返回 EDGE`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm(episodeIndex = 1)
        advanceUntilIdle()

        assertEquals(EpisodeMove.EDGE, vm.onPrevEpisode())
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.episodeIndex)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `中间集上一集回调切到上一集并返回 MOVED`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 2, "2#线路B") } returns Result.success(playInfo("https://b/2.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm(episodeIndex = 2)
        advanceUntilIdle()

        assertEquals(EpisodeMove.MOVED, vm.onPrevEpisode())
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.episodeIndex)
        assertEquals("https://b/1.m3u8", vm.uiState.value.streamUrl)
    }

    @Test
    fun `进度上报透传仓库 含当前线路`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.reportProgress(any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.reportProgress(120, 2700)

        // 第 6 个参数是"上报那一刻"的时间戳：DAO 靠它拒绝迟到旧报覆盖新进度，缺了守卫就会串集
        coVerify(timeout = 3_000) {
            repo.reportProgress(100, 1, 120, 2700, "2#线路B", withArg { check(it > 0L) })
        }
    }

    /**
     * P-3：切集后状态里的 episodeIndex 立刻变成新集，而播放器还挂在旧集上直到新流 setMediaSource。
     * 这段时间的周期上报/退出上报若按状态记账，旧集的分钟数就全记到新集头上。
     */
    @Test
    fun `上报按播放器实际绑定的集与线路而不是状态里的新集`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        val ep2 = CompletableDeferred<Result<LocalRepository.PlayUrlInfo>>()
        coEvery { repo.requestPlay(100, 2, "2#线路B") } coAnswers { ep2.await() }
        coEvery { repo.reportProgress(any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        vm.play(2)
        advanceUntilIdle()   // 状态已是第2集，新流还没回来，播放器仍挂在第1集

        vm.reportProgress(100, 600, episodeIndex = 1, lineKey = "2#线路B")
        advanceUntilIdle()
        coVerify(timeout = 3_000) { repo.reportProgress(100, 1, 100, 600, "2#线路B", any()) }

        ep2.complete(Result.success(playInfo("https://b/2.m3u8", "2#线路B")))
        advanceUntilIdle()
    }

    @Test
    fun `用户主动重试后失败状态和退避状态清空`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.failure(Exception("404"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.failure(Exception("404"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.errorMessage)

        // 重试：失败状态与退避定时（原 3 秒退避）一并复位，两条线路重新各得一次机会
        // （共 2+2=4 次发牌）；带 timeout = 3_000——mockk 历史悠久的老毛病：`coVerify(timeout)` 
        // 仅对"尚未放行"的调用点等待，不接受已经挂起结束的验证点
        vm.play(1)
        advanceUntilIdle()
        coVerify(exactly = 4, timeout = 3_000) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `空白 lineKey 参数被丢弃回落记忆线路`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm(lineKey = "   ")
        advanceUntilIdle()

        assertEquals("2#线路B", vm.uiState.value.lineKey)
        coVerify(exactly = 0) { repo.requestPlay(100, 1, "   ") }
    }

    @Test
    fun `发牌时把起播预算起算时刻写进状态`() = runTest(testDispatcher) {
        var phase = 5_000L
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVmTimed { phase }
        advanceUntilIdle()

        assertEquals(5_000L, vm.uiState.value.routeStartAtMs)
    }

    @Test
    fun `换线后起算时刻按新时刻重新打点`() = runTest(testDispatcher) {
        // 预算是"每条线路"一份：换线不重新打点，第二条线拿到的是上一条烧剩下的残值
        var phase = 5_000L
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVmTimed { phase }
        advanceUntilIdle()
        assertEquals(5_000L, vm.uiState.value.routeStartAtMs)

        phase = 9_000L
        vm.onPlaybackFailed(resumeSec = 250)
        advanceUntilIdle()

        assertEquals("1#线路A", vm.uiState.value.lineKey)
        assertEquals(9_000L, vm.uiState.value.routeStartAtMs)
    }

    @Test
    fun `证书失败按证书口径上报`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(resumeSec = 250, certRejected = true)
        advanceUntilIdle()

        assertEquals("1#线路A", vm.uiState.value.lineKey)
        coVerify(timeout = 3_000) { repo.reportLineFail(100, "2#线路B", true) }
    }

    @Test
    fun `普通播放失败显式按非证书上报`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        vm.onPlaybackFailed(resumeSec = 250)
        advanceUntilIdle()

        coVerify(timeout = 3_000) { repo.reportLineFail(100, "2#线路B", false) }
    }

    /** 逐条试播失败后保留最后续播点，等待用户决定。 */
    @Test
    fun `所有线路逐条失败后可原地重试`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        assertNotEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)

        vm.onPlaybackFailed(600)   // 线路B 挂，还剩线路A：这一页有的救，不许退
        advanceUntilIdle()
        assertFalse("还有候选线路时不能提前把人踢出播放器", vm.uiState.value.failureState == PlayerFailureState.ALL_LINES_FAILED)

        vm.onPlaybackFailed(900)   // 线路A 也挂：候选为空
        advanceUntilIdle()

        assertEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
        assertTrue(vm.uiState.value.canRetry)
    }

    @Test
    fun `本集暂无其他线路时不报线路耗尽`() = runTest(testDispatcher) {
        val epsA = listOf(EpisodeDto(1, "第1集"), EpisodeDto(2, "第2集"), EpisodeDto(3, "第3集"))
        val epsB = listOf(EpisodeDto(1, "第1集"), EpisodeDto(2, "第2集"))
        coEvery { repo.getDetail(100) } returns Result.success(
            VideoDetailDto(
                id = 100, title = "亮剑",
                lines = listOf(
                    LineDto("1#线路A", "线路A", 10, epsA),
                    LineDto("2#线路B", "线路B", 5, epsB)
                ),
                resumeLineKey = "1#线路A"
            )
        )
        coEvery { repo.requestPlay(100, 3, "1#线路A") } returns Result.success(playInfo("https://a/3.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm(episodeIndex = 3)
        advanceUntilIdle()
        vm.onPlaybackFailed(resumeSec = 30)   // 线路A 挂，线路B 没有第3集：候选非空
        advanceUntilIdle()

        assertEquals(noOtherLineMsg, vm.uiState.value.errorMessage)
        assertNotEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
    }

    /** 断网短路只报断网文案、一条线都没判死：这一页等网络恢复按【重试】还要用，不许退 */
    @Test
    fun `断网播放失败不报线路耗尽`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()
        every { NetworkMonitor.currentOnline() } returns false
        vm.onPlaybackFailed(resumeSec = 10)
        advanceUntilIdle()

        assertEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        assertNotEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
    }

    /** 读详情失败落的是另一句文案（线路列表压根没拿到），同样不是"所有线路都无法播放" */
    @Test
    fun `详情读取失败不报线路耗尽`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(Exception("db down"))
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        assertEquals(detailFailMsg, vm.uiState.value.errorMessage)
        assertNotEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
    }

    @Test
    fun `重试后若再次耗尽仍可重试`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("dead"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        assertEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
        assertTrue(vm.uiState.value.canRetry)

        vm.play(1)
        assertFalse("重试开始应清掉上次失败", vm.uiState.value.failureState == PlayerFailureState.ALL_LINES_FAILED)

        advanceUntilIdle()
        assertEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
        assertTrue(vm.uiState.value.canRetry)
    }

    private val third = EpisodeDto(3, "第03集")
    private val longA = lineA.copy(episodes = eps1 + third)

    private fun startAtTwo(vararg lines: LineDto): PlayerViewModel {
        coEvery { repo.getDetail(100) } returns Result.success(detail.copy(lines = lines.toList()))
        coEvery { repo.requestPlay(100, any(), any()) } coAnswers {
            val episode = secondArg<Int>()
            val key = thirdArg<String>()
            Result.success(LocalRepository.PlayUrlInfo("https://fixture.test/$episode", episode, "第${episode}集", key))
        }
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)
        return newVm(lineB.lineKey, resumeSec = 600, episodeIndex = 2)
    }

    @Test
    fun `手动从短线第二集接长线第三集且不降权短线`() = runTest(testDispatcher) {
        val vm = startAtTwo(longA, lineB)
        advanceUntilIdle()
        vm.onNextEpisode()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(3, s.episodeIndex)
        assertEquals(0, s.resumeSec)
        assertEquals(lineA.lineKey, s.lineKey)
        assertEquals(longA.episodes, s.episodes)
        assertTrue(s.notice.orEmpty().contains("线路"))
        coVerify(exactly = 1) { repo.requestPlay(100, 3, lineA.lineKey) }
        coVerify(exactly = 0) { repo.reportLineFail(any(), any(), any()) }
    }

    @Test
    fun `下一集缺失不得从第二集跳到第四集`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineB.copy(episodes = eps1 + EpisodeDto(4, "第4集")))
        advanceUntilIdle()
        vm.onNextEpisode()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.episodeIndex)
        assertNotNull(vm.uiState.value.episodeIssue)
        assertEquals(600, vm.uiState.value.resumeSec)
        assertEquals("https://fixture.test/2", vm.uiState.value.streamUrl)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `同线重复编号不能猜哪一条该连播`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineB.copy(episodes = eps1 + third + third))
        advanceUntilIdle()
        vm.onNextEpisode()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.episodeIndex)
    }

    @Test
    fun `下一集的名称与编号冲突时留在原集`() = runTest(testDispatcher) {
        val vm = startAtTwo(longA, lineB.copy(episodes = eps1 + EpisodeDto(3, "第04集")))
        advanceUntilIdle()
        vm.onNextEpisode()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.episodeIndex)
    }

    @Test
    fun `连续的合并集仍能从一到二接三到四`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineB.copy(episodes = listOf(EpisodeDto(2, "第1-2集"), EpisodeDto(4, "第3-4集"))))
        advanceUntilIdle()
        vm.onNextEpisode()
        advanceUntilIdle()
        assertEquals(4, vm.uiState.value.episodeIndex)
        vm.onPrevEpisode()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.episodeIndex)
    }

    @Test
    fun `同一轮三条线各慢失败十六秒也不回到第一条`() = runTest(testDispatcher) {
        val lineC = lineA.copy(lineKey = "c")
        coEvery { repo.getDetail(100) } returns Result.success(detail.copy(lines = listOf(lineA, lineB, lineC)))
        coEvery { repo.requestPlay(100, 1, any()) } coAnswers {
            Result.success(playInfo("https://fixture.test/1", thirdArg()))
        }
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)
        var now = 0L
        val vm = newVmTimed { now }
        advanceUntilIdle()
        for (line in listOf(lineB, lineA, lineC)) {
            assertEquals(line.lineKey, vm.uiState.value.lineKey)
            now += 16_000
            vm.onPlaybackFailed(600)
            advanceUntilIdle()
        }
        assertEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
        assertTrue(vm.uiState.value.canRetry)
        assertFalse(vm.uiState.value.errorMessage.orEmpty().contains("正在退回"))
        coVerify(exactly = 3) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `无需等待冷却也不能在一轮内重复尝试同一线路`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, any()) } coAnswers {
            Result.success(playInfo("https://fixture.test/1", thirdArg()))
        }
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)
        val vm = PlayerViewModel(repo, 100, 1, 0, null, policy = PlayerPolicy(lineFailBackoffBaseMs = 0),
            noticed = noticed, playback = playback, collectSchedule = collectSchedule)
        advanceUntilIdle()
        vm.onPlaybackFailed(8)
        advanceUntilIdle()
        vm.onPlaybackFailed(8)
        advanceUntilIdle()
        assertEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
        coVerify(exactly = 2) { repo.requestPlay(any(), any(), any()) }
    }

    private fun PlayerSession.listener(vm: PlayerViewModel, position: Long = 0L): Player.Listener {
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.currentPosition } returns position
        every { player.duration } returns 1_200_000L
        return playbackListener(player, vm, { _, sec, _ -> vm.onPlaybackFailed(sec); true }, {})
    }

    @Test
    fun `短线第二集自然结束接长线第三集且不写完结`() = runTest(testDispatcher) {
        val vm = startAtTwo(longA, lineB)
        advanceUntilIdle()
        coEvery { repo.reportProgress(any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)
        val session = PlayerSession(2, lineB.lineKey)
        val listener = session.listener(vm)
        listener.onRenderedFirstFrame()
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        advanceUntilIdle()
        assertFalse(session.seriesEnded)
        assertEquals(3, vm.uiState.value.episodeIndex)
        assertEquals(lineA.lineKey, vm.uiState.value.lineKey)
        coVerify(exactly = 0) { repo.reportProgress(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `首帧前结束只重试本集`() = runTest(testDispatcher) {
        val vm = startAtTwo(longA, lineB)
        advanceUntilIdle()
        val session = PlayerSession(2, lineB.lineKey)
        session.listener(vm).onPlaybackStateChanged(Player.STATE_ENDED)
        advanceUntilIdle()
        assertFalse(session.seriesEnded)
        assertEquals(2, vm.uiState.value.episodeIndex)
        assertEquals(600, vm.uiState.value.resumeSec)
        assertEquals(lineA.lineKey, vm.uiState.value.lineKey)
    }

    @Test
    fun `真末集自然结束仍报告本集片尾`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineA, lineB)
        advanceUntilIdle()
        coEvery { repo.reportProgress(any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)
        val session = PlayerSession(2, lineB.lineKey)
        val listener = session.listener(vm)
        listener.onRenderedFirstFrame()
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        assertTrue(session.seriesEnded)
        coVerify(timeout = 3000) { repo.reportProgress(100, 2, 1200, 1200, lineB.lineKey, any()) }
    }

    @Test
    fun `当前编号有冲突时自然结束不算全剧完结`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineA.copy(episodes = listOf(EpisodeDto(2, "第3集"))), lineB)
        advanceUntilIdle()
        coEvery { repo.reportProgress(any(), any(), any(), any(), any(), any()) } returns Result.success(Unit)
        val session = PlayerSession(2, lineB.lineKey)
        val listener = session.listener(vm)
        listener.onRenderedFirstFrame()
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        assertFalse(session.seriesEnded)
        assertEquals(2, vm.uiState.value.episodeIndex)
        coVerify(exactly = 0) { repo.reportProgress(any(), any(), any(), any(), any(), any()) }
    }

    private fun playbackError() = PlaybackException("fixture", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)

    @Test
    fun `从六百秒换到备用线就绪前报错第三线仍续六百秒`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineA, lineB, lineB.copy(lineKey = "c"))
        advanceUntilIdle()
        vm.onPlaybackFailed(600)
        advanceUntilIdle()
        val session = PlayerSession(2, lineA.lineKey).apply { resumeSeekSec = 600 }
        session.listener(vm).onPlayerError(playbackError())
        advanceUntilIdle()
        assertEquals("c", vm.uiState.value.lineKey)
        assertEquals(600, vm.uiState.value.resumeSec)
    }

    @Test
    fun `就绪执行续播但未出画时离线报错再重试仍续六百秒`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineA, lineB)
        advanceUntilIdle()
        val session = PlayerSession(2, lineB.lineKey).apply { resumeSeekSec = 600 }
        val listener = session.listener(vm)
        listener.onPlaybackStateChanged(Player.STATE_READY)
        every { NetworkMonitor.currentOnline() } returns false
        listener.onPlayerError(playbackError())
        assertEquals(PlayerFailureState.OFFLINE, vm.uiState.value.failureState)
        every { NetworkMonitor.currentOnline() } returns true
        session.retryOnce(vm.uiState.value, vm) {}
        advanceUntilIdle()
        assertEquals(600, vm.uiState.value.resumeSec)
        assertNotNull(vm.uiState.value.streamUrl)
    }

    @Test
    fun `出画并就绪后主动回零换线从零开始`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineA, lineB)
        advanceUntilIdle()
        val session = PlayerSession(2, lineB.lineKey).apply { resumeSeekSec = 600 }
        val listener = session.listener(vm)
        listener.onPlaybackStateChanged(Player.STATE_READY)
        listener.onRenderedFirstFrame()
        listener.onPlayerError(playbackError())
        advanceUntilIdle()
        assertEquals(lineA.lineKey, vm.uiState.value.lineKey)
        assertEquals(0, vm.uiState.value.resumeSec)
    }

    @Test
    fun `切换新集后旧集迟到的结束与报错都不改目标`() = runTest(testDispatcher) {
        val vm = startAtTwo(longA, lineB)
        advanceUntilIdle()
        val listener = PlayerSession(2, lineB.lineKey).listener(vm)
        listener.onRenderedFirstFrame()
        vm.onNextEpisode()
        advanceUntilIdle()
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        listener.onPlayerError(playbackError())
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.episodeIndex)
        assertNotNull(vm.uiState.value.streamUrl)
        assertNull(vm.uiState.value.errorMessage)
        coVerify(exactly = 2) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `播放中断重新计时满三十秒才允许再次尝试首条线`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, any()) } coAnswers {
            Result.success(playInfo("https://fixture.test/shared", thirdArg()))
        }
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)
        val vm = newVmTimed { testScheduler.currentTime }
        advanceUntilIdle()
        val first = vm.uiState.value.requestId
        vm.onPlaybackFailed(600)
        advanceUntilIdle()
        val second = vm.uiState.value.requestId
        assertNotEquals(first, second)
        assertEquals(lineA.lineKey, vm.uiState.value.lineKey)
        awaitStablePlayback { testScheduler.currentTime != 16_000L }
        assertEquals(46_000L, testScheduler.currentTime)
        vm.onStablePlayback(second)
        vm.onPlaybackFailed(646)
        advanceUntilIdle()
        assertEquals(lineB.lineKey, vm.uiState.value.lineKey)
        assertEquals(646, vm.uiState.value.resumeSec)
        assertNotNull(vm.uiState.value.streamUrl)
    }

    @Test
    fun `上一条线迟到的稳定回调不能打开本轮且耗尽后只能主动重试`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, any()) } coAnswers {
            Result.success(playInfo("https://fixture.test/shared", thirdArg()))
        }
        coEvery { repo.reportLineFail(any(), any(), any()) } returns Result.success(Unit)
        var now = 0L
        val vm = newVmTimed { now }
        advanceUntilIdle()
        val old = vm.uiState.value.requestId
        vm.onPlaybackFailed(600)
        advanceUntilIdle()
        now = 40_000
        vm.onStablePlayback(old)
        vm.onPlaybackFailed(601)
        advanceUntilIdle()
        assertEquals(PlayerFailureState.ALL_LINES_FAILED, vm.uiState.value.failureState)
        vm.onPlaybackFailed(0)
        advanceUntilIdle()
        assertEquals(601, vm.uiState.value.resumeSec)
        coVerify(exactly = 2) { repo.requestPlay(any(), any(), any()) }
        PlayerSession(1, lineA.lineKey).retryOnce(vm.uiState.value, vm) {}
        advanceUntilIdle()
        assertEquals(601, vm.uiState.value.resumeSec)
        assertNull(vm.uiState.value.errorMessage)
        assertNotNull(vm.uiState.value.streamUrl)
        coVerify(exactly = 3) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `末集之前的编号冲突也不能宣称全剧看完`() = runTest(testDispatcher) {
        val vm = startAtTwo(lineA.copy(episodes = listOf(EpisodeDto(1, "第2集"))), lineB)
        advanceUntilIdle()
        assertEquals(EpisodeMove.CHOOSE, vm.onNextEpisode())
        assertNotNull(vm.uiState.value.episodeIssue)
    }
}
