package com.redtv.tv.feature.detail

import com.redtv.tv.MainDispatcherRule
import com.redtv.tv.core.di.AppNoticer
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
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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

    /** 八集版：凡是要验「点第 N 集」的用例，那一集必须真在线路里存在，否则校验分支先把它否了 */
    private val longLines = lines.map { it.copy(episodes = (1..8).map { e -> EpisodeDto(e, "第${e}集") }) }

    /** 测速器逐个用例自带，默认不进测速分支 */
    private val tester = mockk<LineSpeedTester>()

    /** 下架提示走注入的 AppNoticer，不碰全局 ServiceLocator（M2 消全局态）。relaxed：未 stub 的成员返回默认值 */
    private val noticed = mockk<AppNoticer>(relaxed = true)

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

        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.selectedLineIndex)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `记忆线路已消失时保持默认首条`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "9#已下架"))

        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()

        assertEquals(0, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `重试加载保留当前已选线路`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "3#线路C"))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.selectedLineIndex)

        vm.loadDetail()
        advanceUntilIdle()

        // 重试不清零：copy 里保留当前选中，否则一失败重选就回到第一条
        assertEquals(2, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `测速赢家占住选中位时重试也不清零`() = runTest(testDispatcher) {
        // 这部没播过（resumeLineKey 为空），选中位是测速赢家占的——重试同样不许把它抹回首条
        stubSpeedTest(
            listOf(
                SpeedSample("1#线路A", 100_000, 1000),
                SpeedSample("2#线路B", 0, 50),
                SpeedSample("3#线路C", 200_000, 1000)
            )
        )
        // 第二轮不再测速：否则赢家会重新占位，把"清零"这个变异伪装成绿
        coEvery { repo.shouldSpeedTest(any(), any()) } returns true andThen false

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.selectedLineIndex)

        vm.loadDetail()
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.selectedLineIndex)
    }

    @Test
    fun `加载失败显示异常信息且可恢复`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.failure(Exception("no such video"))

        val vm = DetailViewModel(repo, 7, noticed = noticed)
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
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "2#线路B"))
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(3, 1200, "2#线路B"))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        assertNull(vm.uiState.value.detail?.resumeEpisodeIndex)

        vm.refreshProgress()
        advanceUntilIdle()

        val d = vm.uiState.value.detail!!
        assertEquals(3, d.resumeEpisodeIndex)
        assertEquals(1200, d.resumePositionSec)
        assertEquals("2#线路B", d.resumeLineKey)
        // 只贴进度：线路仍是上次播过的那条，剧集一条不少，也不该闪一次 loading
        assertEquals(1, vm.uiState.value.selectedLineIndex)
        assertEquals(lines, d.lines)
        assertTrue(vm.uiState.value.isLoading.not())
    }

    @Test
    fun `续播点读取失败时保留上一次显示`() = runTest(testDispatcher) {
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(2, 300, null))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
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

    /** 短时观看尚未持久化，首帧回传后也能看到本集标记。 */
    @Test
    fun `首帧回传后看到此集跟到那一格`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        assertNull(vm.uiState.value.detail?.resumeEpisodeIndex)

        vm.onEpisodeRendered(5)

        val d = vm.uiState.value.detail!!
        assertEquals(5, d.resumeEpisodeIndex)
        // 没看过就是没看过：不能凭空报一个秒数，大按钮要从片头播
        assertNull(d.resumePositionSec)
        // 标记只动剧集：线路一条不少、页面不闪 loading
        assertEquals(lines, d.lines)
        assertTrue(vm.uiState.value.isLoading.not())
    }

    @Test
    fun `点回原来那一集保留已存秒数`() = runTest(testDispatcher) {
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(2, 300, null))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        vm.refreshProgress()
        advanceUntilIdle()
        assertEquals(300, vm.uiState.value.detail?.resumePositionSec)

        vm.onEpisodeRendered(2)

        assertEquals(2, vm.uiState.value.detail?.resumeEpisodeIndex)
        // 接着看同一集：已存进度还在，按下去不该从片头重来
        assertEquals(300, vm.uiState.value.detail?.resumePositionSec)
    }

    @Test
    fun `换到别的集时上一集的秒数不挪用`() = runTest(testDispatcher) {
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(2, 300, null))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        vm.refreshProgress()
        advanceUntilIdle()

        vm.onEpisodeRendered(4)

        // 300 秒是第2集的，挂到第4集上就是跳到半小时开演
        assertEquals(4, vm.uiState.value.detail?.resumeEpisodeIndex)
        assertNull(vm.uiState.value.detail?.resumePositionSec)
    }

    @Test
    fun `播放器返回时库里旧进度不顶掉刚出画的那一集`() = runTest(testDispatcher) {
        // 看不到 30 秒播放器不落库：库里还是上一集，回到详情页标记却跳回去了
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(2, 300, "1#线路A"))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        vm.onEpisodeRendered(6)
        vm.refreshProgress()
        advanceUntilIdle()

        val d = vm.uiState.value.detail!!
        assertEquals(6, d.resumeEpisodeIndex)
        assertNull(d.resumePositionSec)
    }

    @Test
    fun `播放器真写了这一集的进度时以库为准`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        vm.onEpisodeRendered(6)

        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(6, 900, "1#线路A"))
        vm.refreshProgress()
        advanceUntilIdle()

        // 用户点的和库里记的是同一集：秒数是真看过的，必须盖过点击时那份空进度
        assertEquals(6, vm.uiState.value.detail?.resumeEpisodeIndex)
        assertEquals(900, vm.uiState.value.detail?.resumePositionSec)
    }

    @Test
    fun `详情尚未加载时刷新不发多余查询`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        vm.refreshProgress()
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.getResumePoint(7) }
    }

    @Test
    fun `条目下架时转成下架状态而非死路报错`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.failure(VideoGoneException(7))
        coEvery { repo.getTitle(7) } returns "潜伏"

        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertTrue(s.videoGone)
        assertEquals("潜伏", s.goneTitle)
        assertTrue(s.isLoading.not())
        // 墓碑是永久的，不能再走 errorMessage：那条UI摆的是"重新加载"按钮，按下去永远不可能成功
        assertNull(s.errorMessage)
        verify { noticed.notifyVideoGone("潜伏") }
    }

    @Test
    fun `下架条目查不到片名时仍标为下架`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.failure(VideoGoneException(7))
        coEvery { repo.getTitle(7) } returns null

        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.videoGone)
        assertNull(vm.uiState.value.goneTitle)
        // 空串是"没片名也要给个说法"，与 null（无提示）区分开
        verify { noticed.notifyVideoGone(null) }
    }

    @Test
    fun `真正的读库失败仍按错误页处理`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.failure(Exception("db locked"))

        val vm = DetailViewModel(repo, 7, noticed = noticed)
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

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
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
    fun `测速赢家覆盖上次播过的那条`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(resumeLineKey = "2#线路B"))
        stubSpeedTest(
            listOf(
                SpeedSample("1#线路A", 100_000, 1000),
                SpeedSample("2#线路B", 150_000, 1000),
                SpeedSample("3#线路C", 500_000, 1000)
            )
        )

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        advanceUntilIdle()

        // 用户 2026-11-01 需求#3 撤销 10-11 的「速度赢家不抢页」：进页测完就该停在最流畅那条，
        // 记忆线路只决定测速完成前那一瞬的默认位，不再锁住这一页
        coVerify(exactly = 1) { repo.applySpeedResult(7, any(), any()) }
        assertEquals(2, vm.uiState.value.selectedLineIndex)
    }

    /** 打开测速分支，但把测速本身挂住：用来验「本轮还没测完」这一态 */
    private fun stubHangingSpeedTest(resumeWith: CompletableDeferred<List<SpeedSample>>) {
        coEvery { repo.shouldSpeedTest(any(), any()) } returns true
        coEvery { repo.getLineCandidates(7) } returns Result.success(
            lines.map { LineCandidateDto(it.lineKey, "http://x/${it.lineKey}") }
        )
        coEvery { tester.measure(any()) } coAnswers { resumeWith.await() }
        coEvery { repo.applySpeedResult(any(), any(), any()) } returns Result.success(Unit)
    }

    private fun uneven(gate: CompletableDeferred<List<SpeedSample>>): DetailViewModel {
        val uneven = longLines.mapIndexed { i, line -> line.copy(episodes = line.episodes.take(if (i == 1) 2 else 3)) }
        coEvery { repo.getDetail(7) } returns Result.success(
            detail.copy(lines = uneven, resumeEpisodeIndex = 1, resumePositionSec = 95)
        )
        stubHangingSpeedTest(gate)
        return DetailViewModel(repo, 7, tester, noticed = noticed)
    }

    private val speeds = listOf(
        SpeedSample("1#线路A", 100_000, 1000),
        SpeedSample("2#线路B", 500_000, 1000),
        SpeedSample("3#线路C", 200_000, 1000)
    )

    @Test
    fun `最快短线缺第三集时从拥有该集的线路中选最快且不改观看事实`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        val vm = uneven(gate)
        runCurrent()
        val targets = mutableListOf<PlayTarget>()
        vm.requestPlay(3) { targets += it }
        gate.complete(speeds)
        advanceUntilIdle()
        assertEquals(listOf(PlayTarget(3, 0, "3#线路C")), targets)
        assertEquals(1, vm.uiState.value.detail?.resumeEpisodeIndex)
        assertEquals(95, vm.uiState.value.detail?.resumePositionSec)
        assertEquals(PlayTarget(3, 0, "3#线路C"), vm.playTarget(3))
    }

    @Test
    fun `测速中先点三再点二只放行最后一集`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        val vm = uneven(gate)
        runCurrent()
        val targets = mutableListOf<PlayTarget>()
        vm.requestPlay(3) { targets += it }
        vm.requestPlay(2) { targets += it }
        gate.complete(speeds)
        advanceUntilIdle()
        assertEquals(listOf(PlayTarget(2, 0, "2#线路B")), targets)
    }

    @Test
    fun `准备播放可取消且测速结束不再跳转`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        val vm = uneven(gate)
        runCurrent()
        vm.requestPlay(3) { error("返回后不能跳转") }
        assertEquals(3, vm.uiState.value.pendingEpisodeIndex)
        assertEquals(1, vm.uiState.value.detail?.resumeEpisodeIndex)
        vm.cancelPlay()
        assertNull(vm.uiState.value.pendingEpisodeIndex)
        gate.complete(speeds)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.detail?.resumeEpisodeIndex)
        assertEquals(listOf(1, 2, 3), vm.uiState.value.detail!!.playableEpisodes(1).map { it.episodeIndex })
        vm.requestPlay(99) { error("不存在的集数不能跳转") }
        assertEquals(99, vm.uiState.value.unavailableEpisodeIndex)
        var ready: PlayTarget? = null
        vm.requestPlay(3) { ready = it }
        assertNull(vm.uiState.value.unavailableEpisodeIndex)
        assertEquals(PlayTarget(3, 0, "3#线路C"), ready)
    }

    @Test
    fun `续播目标不随短线胜出降到首集`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        val vm = uneven(gate)
        runCurrent()
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(3, 600, "1#线路A"))
        vm.refreshProgress()
        runCurrent()
        var ready: PlayTarget? = null
        vm.requestPlay { ready = it }
        assertEquals(3, vm.uiState.value.pendingEpisodeIndex)
        gate.complete(speeds)
        advanceUntilIdle()
        assertEquals(PlayTarget(3, 600, "3#线路C"), ready)
        assertNull(vm.uiState.value.pendingEpisodeIndex)
    }

    @Test
    fun `测速超时也保留最后一次选集`() = runTest(testDispatcher) {
        val vm = uneven(CompletableDeferred())
        runCurrent()
        val targets = mutableListOf<PlayTarget>()
        vm.requestPlay(2) { targets += it }
        vm.requestPlay(3) { targets += it }
        advanceUntilIdle()
        assertEquals(listOf(PlayTarget(3, 0, "1#线路A")), targets)
    }

    /** 需求#3（2026-11-01）：进页测速没跑完就点播放，不许用没测过的线路起播 */
    @Test
    fun `测速没跑完时点播放不进播放器`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        stubHangingSpeedTest(gate)

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        runCurrent()
        assertTrue("测速进行中却没点亮等待态：这一页没有告诉用户还要等", vm.uiState.value.waitingForSpeedTest)

        var fired = false
        vm.requestPlay { fired = true }
        runCurrent()

        assertTrue("测速未完就把用户送进播放器了", fired.not())
        assertTrue(vm.uiState.value.waitingForSpeedTest)
    }

    @Test
    fun `测速结束后放行且用的是最快那条`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        stubHangingSpeedTest(gate)

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        runCurrent()

        var target: PlayTarget? = null
        vm.requestPlay { target = it }
        runCurrent()
        assertNull(target)

        gate.complete(
            listOf(
                SpeedSample("1#线路A", 100_000, 1000),
                SpeedSample("2#线路B", 150_000, 1000),
                SpeedSample("3#线路C", 500_000, 1000)
            )
        )
        advanceUntilIdle()

        // 排队的那一下点的是大按钮：集数取当前线路首集，线路必须是刚测出来最快的那条
        assertEquals("3#线路C", target?.lineKey)
        assertEquals(1, target?.episodeIndex)
        assertEquals(0, target?.resumeSec)
        assertTrue(vm.uiState.value.waitingForSpeedTest.not())
    }

    @Test
    fun `没进测速分支时点播放立刻进`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.waitingForSpeedTest.not())

        var target: PlayTarget? = null
        vm.requestPlay { target = it }

        // 12 小时内测过：不该让用户白等一个永远不会来的回调
        assertEquals("1#线路A", target?.lineKey)
    }

    @Test
    fun `等待期间重复点击只放行一次`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        stubHangingSpeedTest(gate)

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        runCurrent()

        var fired = 0
        vm.requestPlay { fired++ }
        vm.requestPlay { fired++ }
        vm.requestPlay { fired++ }
        runCurrent()
        assertEquals(0, fired)

        gate.complete(listOf(
            SpeedSample("1#线路A", 100_000, 1000),
            SpeedSample("2#线路B", 150_000, 1000),
            SpeedSample("3#线路C", 200_000, 1000)
        ))
        advanceUntilIdle()

        // 手抖连按三下不该在测完后连开三次播放器
        assertEquals(1, fired)
    }

    @Test
    fun `测速卡住到超时也要放行`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<List<SpeedSample>>()
        stubHangingSpeedTest(gate)

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        runCurrent()

        var fired = false
        vm.requestPlay { fired = true }
        runCurrent()
        assertTrue(fired.not())

        // 整轮封顶到点后这轮直接放弃：门不许永远关着，否则按钮成了死的
        advanceUntilIdle()

        assertTrue("测速超时后排队的点击被永久吞掉", fired)
        assertTrue(vm.uiState.value.waitingForSpeedTest.not())
    }

    @Test
    fun `等待期间点的集数测完后照那一集进`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(lines = longLines))
        val gate = CompletableDeferred<List<SpeedSample>>()
        stubHangingSpeedTest(gate)

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        runCurrent()

        var target: PlayTarget? = null
        vm.requestPlay(4) { target = it }
        runCurrent()
        assertNull(target)

        gate.complete(listOf(
            SpeedSample("1#线路A", 100_000, 1000),
            SpeedSample("2#线路B", 150_000, 1000),
            SpeedSample("3#线路C", 200_000, 1000)
        ))
        advanceUntilIdle()

        // 集数是用户点的那一集，线路是测完后最快的那一条——两者都取放行的那一刻的现值
        assertEquals(4, target?.episodeIndex)
        assertEquals("3#线路C", target?.lineKey)
        // 第4集没看过：秒数必须是 0，从片头放
        assertEquals(0, target?.resumeSec)
    }

    @Test
    fun `续播集播放时带上已存秒数`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(lines = longLines))
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(2, 300, null))
        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        advanceUntilIdle()
        vm.refreshProgress()
        advanceUntilIdle()

        var target: PlayTarget? = null
        vm.requestPlay { target = it }

        // 大按钮走的就是续播那一集：集数和秒数都得是库里那条
        assertEquals(2, target?.episodeIndex)
        assertEquals(300, target?.resumeSec)
    }

    @Test
    fun `显式请求线路中不存在的集数时不生成播放目标`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()

        assertNull(vm.playTarget(999))
    }

    @Test
    fun `负数续播秒数在播放目标中归零`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns Result.success(detail.copy(lines = longLines))
        coEvery { repo.getResumePoint(7) } returns Result.success(WatchResumeDto(2, -7, null))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()
        vm.refreshProgress()
        advanceUntilIdle()

        assertEquals(0, vm.playTarget()?.resumeSec)
    }

    @Test
    fun `过期续播集回落当前线路实际首集并清零秒数`() = runTest(testDispatcher) {
        val episodes = listOf(EpisodeDto(3, "第3集"), EpisodeDto(5, "第5集"))
        val currentDetail = detail.copy(lines = listOf(lines.first().copy(episodes = episodes)))
        coEvery { repo.getDetail(7) } returns Result.success(currentDetail.copy(
            resumeEpisodeIndex = 999,
            resumePositionSec = 90
        ))
        val vm = DetailViewModel(repo, 7, noticed = noticed)
        advanceUntilIdle()

        val target = vm.playTarget()
        assertEquals(3, target?.episodeIndex)
        assertEquals(0, target?.resumeSec)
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

        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        advanceUntilIdle()

        coVerify(exactly = 1) {
            repo.applySpeedResult(7, mapOf("1#线路A" to -50, "2#线路B" to -50, "3#线路C" to -50), any())
        }
        assertEquals(0, vm.uiState.value.selectedLineIndex)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `12小时内测过就不再打扰`() = runTest(testDispatcher) {
        val vm = DetailViewModel(repo, 7, tester, noticed = noticed)
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.getLineCandidates(7) }
        coVerify(exactly = 0) { tester.measure(any()) }
        assertTrue(vm.uiState.value.isLoading.not())
    }

    @Test
    fun `只有一条线路时没得比不测速`() = runTest(testDispatcher) {
        coEvery { repo.getDetail(7) } returns
            Result.success(detail.copy(lines = listOf(lines.first())))

        DetailViewModel(repo, 7, tester, noticed = noticed)
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.shouldSpeedTest(any(), any()) }
    }
}
