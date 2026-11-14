package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.BlockedItemDto
import com.redtv.tv.core.data.BlockedPageDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.data.ReviewQueueDto
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.di.AppNoticer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReviewViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainRule = com.redtv.tv.MainDispatcherRule(testDispatcher)

    private val repo = mockk<LocalRepository>()
    private val noticed = mockk<AppNoticer>(relaxed = true)

    private val suspect = ReviewItemDto(
        videoId = 11, title = "某部自采剧", year = "2031", synopsis = "完全对不上的简介",
        category = "国产剧", sourceName = "天堂资源", lineCount = 6, episodeCount = 30,
        collectedAt = 1_700_000_000_000L
    )
    private val listed = ReviewItemDto(
        videoId = 12, title = "亮剑", year = "2005", synopsis = "Loading...",
        category = "抗战剧", doubanListed = true, synopsisListed = true
    )

    private fun stubQueue(
        vararg items: ReviewItemDto,
        truncated: Boolean = false,
        scannedUntil: Long = 0L,
        modelMissing: Boolean = false
    ) {
        coEvery { repo.getReviewQueue() } returns Result.success(
            ReviewQueueDto(
                items = items.toList(), sinceMs = 999L, truncated = truncated,
                scannedUntilMs = scannedUntil, modelMissing = modelMissing
            )
        )
        // 拦停分区一并补桩：VM 从现在起会同时读两页，缺这一句凡是走 stubQueue 的测试全红——
        // 那不是它们变了，是新依赖没给桩。既有断言一条都不许动。
        coEvery { repo.getBlockedPage() } returns Result.success(BlockedPageDto())
    }

    @Test
    fun `进复查页读到的就是上次游标之后的新增`() = runTest(testDispatcher) {
        stubQueue(suspect, listed)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.isLoading)
        assertEquals(999L, s.sinceMs)
        assertEquals(listOf(11L, 12L), s.items.map { it.videoId })
        coVerify(exactly = 1) { repo.getReviewQueue() }
    }

    /**
     * 要盯的置顶：豆瓣双证据齐全、但题名长得不像剧名的那一条，也要排到有豆瓣证据的那条前面。
     * 排序只动人眼看的顺序，不动队列内容——一条都不会因此被漏看或多看。
     */
    @Test
    fun `标红的条目排在前面`() = runTest(testDispatcher) {
        val longTitle = ReviewItemDto(
            videoId = 13, title = "携女和离我转身嫁给大将军", doubanListed = true, synopsisListed = true
        )
        stubQueue(listed, longTitle)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertEquals(listOf(13L, 12L), vm.uiState.value.items.map { it.videoId })
    }

    @Test
    fun `队列读失败不该把页面卡在加载态`() = runTest(testDispatcher) {
        coEvery { repo.getReviewQueue() } returns Result.failure(Exception("db locked"))
        coEvery { repo.getBlockedPage() } returns Result.failure(Exception("db locked"))

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.items.isEmpty())
    }

    @Test
    fun `一键清退只动按的那一条，退完立刻从队列里消失`() = runTest(testDispatcher) {
        stubQueue(suspect, listed)
        coEvery { repo.purgeReviewed(11) } returns Result.success(6)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.purge(suspect)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(listOf(12L), s.items.map { it.videoId })
        assertEquals("「某部自采剧」已清退：6 条线路一起下架，采集端不会再采回它", s.notice)
        coVerify(exactly = 1) { repo.purgeReviewed(11) }
        coVerify(exactly = 0) { repo.purgeReviewed(12) }
    }

    @Test
    fun `清退写库失败时队列原样不动，并且说清楚没动`() = runTest(testDispatcher) {
        stubQueue(suspect, listed)
        coEvery { repo.purgeReviewed(11) } returns Result.failure(Exception("db locked"))

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.purge(suspect)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(listOf(11L, 12L), s.items.map { it.videoId })
        assertTrue(s.notice!!.contains("清退失败"))
        assertTrue(s.notice!!.contains("片库没动"))
    }

    @Test
    fun `本次复查完成后反馈告诉用户下次只看新长的`() = runTest(testDispatcher) {
        stubQueue(suspect, scannedUntil = suspect.collectedAt)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.markReviewDone(any()) }
        assertTrue(vm.uiState.value.notice!!.contains("下次进来"))
    }

    @Test
    fun `游标没写上就别谎报完成`() = runTest(testDispatcher) {
        stubQueue(suspect, scannedUntil = suspect.collectedAt)
        coEvery { repo.markReviewDone(any()) } returns Result.failure(Exception("prefs 写失败"))

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.notice!!.contains("没写上"))
    }

    /**
     * DEF-R-A（方案 A2）之后，游标的口径再往前走一步：它推的是仓库给的**扫描边界**（那一窗最后一行），
     * 不再由页面拿展示项算。展示项已经被模型筛过、还按分数重排过，拿它当边界就会漏掉夹在中间、
     * 没列出来的普通新增——那些行会被永久压在游标下面。
     * 这里故意让边界（t+900）远在本页最大时间（t+300）之外，页面若还自己算 maxOf 就会红在这一行。
     *
     * 三条的符合度是 0.1 / 0.5 / 0.9（升序＝最像非红的在前），入库时间打乱摆，
     * 于是"排序只认符合度（升序）、UNSCORED 不参与"这一句和 :187 的断言同一口径一起钉住：方向若翻回降序，这里就红。
     */
    @Test
    fun `截断时游标推到扫描边界，不是展示项的最大时间`() = runTest(testDispatcher) {
        val t = 1_700_000_000_000L
        val boundary = t + 900
        val mostSuspect = listed.copy(videoId = 1, collectedAt = t + 200, redFit = 0.1)
        val middleFit = listed.copy(videoId = 2, collectedAt = t + 100, redFit = 0.5)
        val mostRed = listed.copy(videoId = 3, collectedAt = t + 300, redFit = 0.9)
        stubQueue(mostRed, middleFit, mostSuspect, truncated = true, scannedUntil = boundary)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        assertEquals(
            "排序只认符合度（升序），和入库时间无关",
            listOf(1L, 2L, 3L), vm.uiState.value.items.map { it.videoId }
        )
        assertEquals("扫描边界要原样带进状态", boundary, vm.uiState.value.scannedUntilMs)

        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.markReviewDone(boundary) }
        coVerify(exactly = 0) { repo.markReviewDone(t + 300) }
    }

    @Test
    fun `没截断时游标同样推到扫描边界`() = runTest(testDispatcher) {
        val t = 1_700_000_000_000L
        stubQueue(
            suspect.copy(videoId = 1, collectedAt = t + 200),
            suspect.copy(videoId = 2, collectedAt = t + 300),
            truncated = false, scannedUntil = t + 700
        )
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.markReviewDone(t + 700) }
    }

    /**
     * 读队列失败时页面是空的，此时若还照旧写一个"全库最新"进去，等于把一整批没看过的条目一键翻篇。
     * 没有条目就没有本轮可记，一个字都不写。
     */
    @Test
    fun `这一页没有条目时按完成也不写游标`() = runTest(testDispatcher) {
        stubQueue()
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        coVerify(exactly = 0) { repo.markReviewDone(any()) }
    }

    /**
     * 筛过之后「页面空」不等于「没东西可看」：这一窗全是普通新增、没有一条存疑，行照样被逐条看过。
     * 早退条件因此从「items 空」改成「一行都没扫到」（扫描边界没走过游标）。
     * 若还按旧条件早退，游标永远推不动，下一轮还是这一窗。
     */
    @Test
    fun `这一页没有条目但确实扫过，按完成照样推游标`() = runTest(testDispatcher) {
        stubQueue(scannedUntil = 1_700_000_000_500L)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.markReviewDone(1_700_000_000_500L) }
    }

    /** 模型没装好时队列照样只列待确认行；`modelMissing` 只影响页头那句解释文字 */
    @Test
    fun `模型不可用时页面要知道`() = runTest(testDispatcher) {
        stubQueue(suspect, scannedUntil = suspect.collectedAt, modelMissing = true)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.modelMissing)
    }

    /**
     * 面板就在设置页右栏里，进这一组时 Composition 会再叫一次 load()；
     * 构造时 init 已经叫过一次。两次都在同一个调度回合里排着，不加取消就会白查一遍库。
     */
    @Test
    fun `进面板时重复 load 只查一次库`() = runTest(testDispatcher) {
        stubQueue(suspect)

        val vm = ReviewViewModel(repo, noticed)
        vm.load()
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.getReviewQueue() }
    }

    /**
     * 左列「待查 N 部」由设置页自己持有，复查面板改完库必须让它重读一次。
     * 版本号就是那条通知：内容没变就不该翻，变了（清退/推游标/重载）才翻。
     */
    @Test
    fun `队列读成功后数据版本往前走`() = runTest(testDispatcher) {
        stubQueue(suspect)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertTrue("读成功后必须通知设置页重读待查数", vm.uiState.value.dataVersion > 0)
    }

    @Test
    fun `清退成功后数据版本往前走，失败不动`() = runTest(testDispatcher) {
        stubQueue(suspect, listed)
        coEvery { repo.purgeReviewed(11) } returns Result.success(6)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        val before = vm.uiState.value.dataVersion
        vm.purge(suspect)
        advanceUntilIdle()
        assertEquals(before + 1, vm.uiState.value.dataVersion)

        coEvery { repo.purgeReviewed(12) } returns Result.failure(Exception("db locked"))
        vm.purge(listed)
        advanceUntilIdle()
        assertEquals("失败没改库，左列计数不该被叫去重读", before + 1, vm.uiState.value.dataVersion)
    }

    @Test
    fun `本次复查记上后数据版本往前走`() = runTest(testDispatcher) {
        stubQueue(suspect, scannedUntil = suspect.collectedAt)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        val before = vm.uiState.value.dataVersion
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        assertEquals(before + 1, vm.uiState.value.dataVersion)
    }

    /** 截断时下一轮进来列的是升序队列的后一批（比本页更新），反馈不能再承诺"只看新采的" */
    @Test
    fun `截断时的反馈说下次接着看较新的`() = runTest(testDispatcher) {
        stubQueue(suspect, truncated = true, scannedUntil = suspect.collectedAt)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        val notice = vm.uiState.value.notice!!
        assertTrue("要说清下一轮接着看后一批：$notice", notice.contains("接着看较新的"))
        assertFalse("截断时不能承诺只看新采的：$notice", notice.contains("只看这一轮"))
    }

    @Test
    fun `第一次按只出确认，游标一个字都不写`() = runTest(testDispatcher) {
        stubQueue(suspect, listed)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        // 这里不能 advanceUntilIdle：它会把虚拟时间一路推到确认窗口之外，把待确认自己等成了收回
        vm.requestMarkDone()

        assertTrue(vm.uiState.value.confirmMarkDone)
        coVerify(exactly = 0) { repo.markReviewDone(any()) }
        assertEquals(listOf(11L, 12L), vm.uiState.value.items.map { it.videoId })
    }

    @Test
    fun `按完第二下确认态就收回，不会一直挂着`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        vm.requestMarkDone()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.confirmMarkDone)
    }

    @Test
    fun `过了确认窗口没人按，确认态自己收回`() = runTest(testDispatcher) {
        stubQueue(suspect)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        assertTrue(vm.uiState.value.confirmMarkDone)

        advanceTimeBy(ReviewViewModel.MARK_DONE_CONFIRM_WINDOW_MS + 1)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.confirmMarkDone)
        coVerify(exactly = 0) { repo.markReviewDone(any()) }
    }

    @Test
    fun `窗口过后那一行已经收回，再按一次还是只出确认`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.markReviewDone(any()) } returns Result.success(Unit)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.requestMarkDone()
        advanceTimeBy(ReviewViewModel.MARK_DONE_CONFIRM_WINDOW_MS + 1)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.confirmMarkDone)

        vm.requestMarkDone()

        assertTrue(vm.uiState.value.confirmMarkDone)
        coVerify(exactly = 0) { repo.markReviewDone(any()) }
    }

    @Test
    fun `确认态挂着的这一轮不该顺手把上一条反馈也留在屏上`() = runTest(testDispatcher) {
        stubQueue(suspect, listed)
        coEvery { repo.purgeReviewed(11) } returns Result.success(6)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.purge(suspect)
        advanceUntilIdle()

        vm.requestMarkDone()

        assertEquals(null, vm.uiState.value.notice)
    }

    @Test
    fun `超过一页时提示先退完再接着看`() = runTest(testDispatcher) {
        stubQueue(suspect, truncated = true)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.truncated)
    }

    @Test
    fun `界面读走反馈后把它清空`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.purgeReviewed(11) } returns Result.success(6)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.purge(suspect)
        advanceUntilIdle()
        vm.clearNotice()

        assertEquals(null, vm.uiState.value.notice)
    }

    /** 空模型时全批都是 UNSCORED（-1），主键相同 → 顺序必须与今天逐条一致，这条是"零可见变化"的证据 */
    @Test
    fun `模型没打分时顺序与今天一致`() = runTest(testDispatcher) {
        stubQueue(listed, suspect)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertEquals(listOf(11L, 12L), vm.uiState.value.items.map { it.videoId })
    }

    /**
     * 排序主键是模型给的**符合度**，升序＝最像非红的置顶：豆瓣证据齐全、但模型说它最不像红色的那条，
     * 要顶到更像红色的那条前面（原 `模型分数高的排在最前`——B9 把分数语义换成符合度，方向跟着翻）。
     */
    @Test
    fun `模型符合度低的排在最前`() = runTest(testDispatcher) {
        val mostSuspect = listed.copy(
            videoId = 12, redFit = 1.0 - 0.91, notRedReason = "总裁", notRedReasonSource = "title"
        )
        val mostRed = listed.copy(videoId = 13, redFit = 0.93, notRedReasonSource = FilterRouter.MODEL_SOURCE)
        stubQueue(mostRed, mostSuspect)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertEquals(listOf(12L, 13L), vm.uiState.value.items.map { it.videoId })
    }

    /**
     * 「没算」不参与排序：`UNSCORED` 是 -1，朴素升序会把它顶到最前——那是把"模型没给答案"演成
     * "最像非红"，一屏没角标的行排在顶端，人只会以为模型在瞎说。它必须落在**最后**。
     * 混一页（一条没算 + 两条有分）钉住这一点。
     */
    @Test
    fun `没算的排在最后`() = runTest(testDispatcher) {
        val unscored = listed.copy(videoId = 14)
        val mostSuspect = listed.copy(videoId = 15, redFit = 0.1)
        val mostRed = listed.copy(videoId = 16, redFit = 0.9)
        stubQueue(mostRed, unscored, mostSuspect)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertEquals(listOf(15L, 16L, 14L), vm.uiState.value.items.map { it.videoId })
    }

    private val blockedItem = BlockedItemDto(
        videoId = 77, title = "总裁的替身新娘", year = "2024", lineCount = 12, collectedAt = 1_700_000_000_000L
    )

    /** 出厂阈值不可达 ⇒ 这一页永远是空的。这条测的是"空的时候页面不假装有东西" */
    @Test
    fun `没有拦停条目时分区是空的`() = runTest(testDispatcher) {
        stubQueue(suspect)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.blocked.isEmpty())
        assertEquals(0, vm.uiState.value.blockedTotal)
    }

    /** 一键放行：不弹二次确认（放行是"减少限制"的方向，与清退相反），点完重取两页 */
    @Test
    fun `放行按一次仓库并重载`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.getBlockedPage() } returns Result.success(
            BlockedPageDto(items = listOf(blockedItem), total = 1)
        ) andThen Result.success(BlockedPageDto())
        coEvery { repo.releaseBlocked(77L) } returns Result.success(true)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        assertEquals(listOf(77L), vm.uiState.value.blocked.map { it.videoId })

        vm.release(blockedItem)
        advanceUntilIdle()

        coVerify(exactly = 1) { repo.releaseBlocked(77L) }
        assertEquals("已放行《总裁的替身新娘》", vm.uiState.value.notice)
        assertTrue("重载后拦停分区应当清空（stub 的 andThen 第二次返回空页）", vm.uiState.value.blocked.isEmpty())
    }

    /**
     * 放行写库失败这一半分支。审查轮补的：只测成功半边的话，"失败也报已放行"这种谎就没人拦。
     * 断言两件事：话要说没放行，条目要还留在分区里（库里它确实还是拦停态，页面上不能凭空少一条）。
     */
    @Test
    fun `放行失败时说清楚没放行`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.getBlockedPage() } returns Result.success(
            BlockedPageDto(items = listOf(blockedItem), total = 1)
        )
        coEvery { repo.releaseBlocked(77L) } returns Result.failure(Exception("db locked"))

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.release(blockedItem)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.notice!!.contains("放行失败"))
        assertEquals(listOf(77L), vm.uiState.value.blocked.map { it.videoId })
    }

    /**
     * 「改了 0 行」不是放行成功：这条要么早就不是拦停行，要么已被别人放行过，片库一寸没动。
     * 审查轮修的就是这个谎——仓库只回 `Result.success(Unit)`、把 UPDATE 的影响行数丢在 Log 里，
     * 于是 0 行的空操作也照样对用户说"已放行"。
     * 反过来越权的那一半也不许过：真放了行（success(true)）却报失败，等于逼人再按一次。
     */
    @Test
    fun `放行改了 0 行时不许说已放行`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.getBlockedPage() } returns Result.success(
            BlockedPageDto(items = listOf(blockedItem), total = 1)
        )
        coEvery { repo.releaseBlocked(77L) } returns Result.success(false)

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        vm.release(blockedItem)
        advanceUntilIdle()

        val notice = vm.uiState.value.notice!!
        assertFalse("影响 0 行也报「已放行」是对用户撒谎：$notice", notice.contains("已放行"))
        assertTrue("要说清这一条没被放行：$notice", notice.contains("未放行"))
    }

    /** 拦停页单独读失败：分区回落为空，既不卡加载态，也不拿待查队列那一半的成功来顶数 */
    @Test
    fun `拦停页读失败时分区回落为空`() = runTest(testDispatcher) {
        stubQueue(suspect)
        coEvery { repo.getBlockedPage() } returns Result.failure(Exception("db locked"))

        val vm = ReviewViewModel(repo, noticed)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.isLoading)
        assertEquals(listOf(11L), s.items.map { it.videoId })
        assertTrue(s.blocked.isEmpty())
        assertEquals(0, s.blockedTotal)
    }
}
