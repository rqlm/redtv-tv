package com.redtv.tv.feature.player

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
    private val allLinesDeadMsg = "所有线路都无法播放，正在退回详情页另选线路"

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
        assertTrue("中间集放完要自动接上下一集", vm.onNextEpisode())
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
        assertFalse("末集没有下一集可接，调用方要自己收场", vm.onNextEpisode())
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.episodeIndex)
        assertEquals(urlBefore, vm.uiState.value.streamUrl)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    /**
     * DEF-QA-PREV-1：首集按【上】时 `onPrevEpisode()` 静默 no-op，屏幕上却照样弹「上一集」气泡。
     * 与 `onNextEpisode()` 的「已经是最后一集」口径对齐：返回 false 由调用方改成「已经是第一集」。
     */
    @Test
    fun `首集时上一集回调不动作并返回 false`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm(episodeIndex = 1)
        advanceUntilIdle()

        assertFalse("首集没有上一集可切，调用方要自己出提示", vm.onPrevEpisode())
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.episodeIndex)
        coVerify(exactly = 1) { repo.requestPlay(any(), any(), any()) }
    }

    @Test
    fun `中间集上一集回调切到上一集并返回 true`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 2, "2#线路B") } returns Result.success(playInfo("https://b/2.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm(episodeIndex = 2)
        advanceUntilIdle()

        assertTrue(vm.onPrevEpisode())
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

    /**
     * 需求#5（2026-11-01）：所有线路都无法播放时退出播放器、回到详情页。
     * 走的是"两条线都真起播过、逐条判死"这条路（用户实际遇到的那款），不是发牌即败。
     */
    @Test
    fun `所有线路逐条判死后置自动退回标志`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))
        coEvery { repo.requestPlay(100, 1, "1#线路A") } returns Result.success(playInfo("https://a/1.m3u8", "1#线路A"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.noPlayableLine)

        vm.onPlaybackFailed(600)   // 线路B 挂，还剩线路A：这一页有的救，不许退
        advanceUntilIdle()
        assertFalse("还有候选线路时不能提前把人踢出播放器", vm.uiState.value.noPlayableLine)

        vm.onPlaybackFailed(900)   // 线路A 也挂：候选为空
        advanceUntilIdle()

        assertTrue(vm.uiState.value.noPlayableLine)
    }

    /**
     * 自动退回的判据必须是"候选为空"这一终态，不能挂在 errorMessage 上——
     * 「本集暂无其他线路」也落错误页，但线路是活的，退回详情页等于把还能看的片子判死。
     */
    @Test
    fun `本集暂无其他线路时不置自动退回`() = runTest(testDispatcher) {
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
        assertFalse(vm.uiState.value.noPlayableLine)
    }

    /** 断网短路只报断网文案、一条线都没判死：这一页等网络恢复按【重试】还要用，不许退 */
    @Test
    fun `断网播放失败不置自动退回`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(100, 1, "2#线路B") } returns Result.success(playInfo("https://b/1.m3u8", "2#线路B"))

        val vm = newVm()
        advanceUntilIdle()
        every { NetworkMonitor.currentOnline() } returns false
        vm.onPlaybackFailed(resumeSec = 10)
        advanceUntilIdle()

        assertEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.noPlayableLine)
    }

    /** 读详情失败落的是另一句文案（线路列表压根没拿到），同样不是"所有线路都无法播放" */
    @Test
    fun `详情读取失败不置自动退回`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(100) } returns Result.failure(Exception("db down"))
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("这条根本不该被调用"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()

        assertEquals(detailFailMsg, vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.noPlayableLine)
    }

    /**
     * 重试必须先关门：这一格是 UI 那次 `LaunchedEffect(state.noPlayableLine)` 的键，
     * 留在 true 的话第二次判死键值没变，等待协程不会重排——用户按了重试、又全败，页面就赖着不走了。
     */
    @Test
    fun `重试清零后再次判死会重新置位`() = runTest(testDispatcher) {
        coEvery { repo.requestPlay(any(), any(), any()) } returns Result.failure(Exception("dead"))
        coEvery { repo.reportLineFail(any(), any()) } returns Result.success(Unit)

        val vm = newVm()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.noPlayableLine)

        vm.play(1)
        assertFalse("重新起播就得把退回的门关回去", vm.uiState.value.noPlayableLine)

        advanceUntilIdle()
        assertTrue(vm.uiState.value.noPlayableLine)
    }
}
