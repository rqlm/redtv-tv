package com.redtv.tv.core.data

import com.redtv.tv.core.spider.FilterRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 采后复查页「只列值得人看的那几条」的两个纯函数：判据（[ReviewItemDto.doubtful]）与扫描窗口（[ReviewWindow.pick]）。
 *
 * MOD-1C 起判据落在库内三态 `mod1_state` 上：**2＝待确认**进队列，1＝符合还要看证据有没有缺口。
 * 分数本身不再是判据（旧 n-gram 的 0.75 存疑线已随三态落库退场）。
 */
class ReviewDoubtWindowTest {

    private fun row(
        id: Long,
        at: Long,
        state: Int = FilterRouter.STATE_FIT,
        douban: Boolean = true,
        synopsis: Boolean = true,
        title: String = "剧$id"
    ) = ReviewItemDto(
        videoId = id,
        title = title,
        collectedAt = at,
        doubanListed = douban,
        synopsisListed = synopsis,
        mod1State = state
    )

    // ---- 判据 ----

    @Test
    fun `待确认进队列`() {
        val item = ReviewItemDto(
            title = "某剧",
            doubanListed = true,
            synopsisListed = true,
            mod1State = FilterRouter.STATE_DOUBT
        )
        assertTrue("证据齐全也不影响：库内判待确认就该进队列", item.doubtful)
    }

    @Test
    fun `符合且有豆瓣证据的不进队列`() {
        val item = ReviewItemDto(
            title = "某剧",
            doubanListed = true,
            synopsisListed = true,
            mod1State = FilterRouter.STATE_FIT
        )
        assertFalse(item.doubtful)
    }

    @Test
    fun `符合但证据缺口仍进队列`() {
        val item = ReviewItemDto(title = "某剧", mod1State = FilterRouter.STATE_FIT)
        assertTrue(item.doubtful)
    }

    @Test
    fun `证据缺口单独就是存疑：库里判符合也照列`() {
        assertTrue(
            "豆瓣两份证据都缺，库里判符合也还是没人核过",
            row(1, 1, douban = false, synopsis = false).doubtful
        )
        assertTrue(
            "题名长得不像剧名（FILTER-F4a），证据齐全也照样标红",
            row(2, 1, title = "携女和离我转身嫁给大将军").doubtful
        )
    }

    @Test
    fun `只有一份豆瓣证据也算齐全，不因此进复查页`() {
        assertFalse(
            "片单与简介总表是两份独立证据：缺一份不等于「两份都查不到」，PC 端 gap 同样是两份全缺才成立",
            row(1, 1, douban = true, synopsis = false).doubtful
        )
        assertFalse(
            "反过来也一样：总表有、片单没有，仍是证据齐全",
            row(2, 1, douban = false, synopsis = true).doubtful
        )
    }

    @Test
    fun `库里判符合且证据齐，redFit 没算也不进队列`() {
        assertFalse(
            "UNSCORED 是「没算」不是「算了一半」：三态判符合、证据齐全时它就是今天那种普通新增",
            row(1, 1).doubtful
        )
    }

    // ---- 扫描窗口 ----

    @Test
    fun `窗口里只给存疑的那些，其余只是被看过`() {
        val rows = listOf(row(1, 100), row(2, 200, state = FilterRouter.STATE_DOUBT), row(3, 300))

        val picked = ReviewWindow.pick(rows, pageLimit = 100, modelMissing = false)

        assertEquals("只有第 2 条待确认", listOf(2L), picked.items.map { it.videoId })
        assertEquals("非存疑的两条也要算「看过」，游标推到窗口最后一行", 300L, picked.scannedUntilMs)
        assertFalse("三个行装得进一窗，谈不上截断", picked.truncated)
    }

    /**
     * 这一条是「空页也能推游标」的那一半：今天 `markDone` 见到空列表就早退，
     * 于是一批全是普通新增的窗口永远推不动游标，下次还是这几行——筛完之后这会是常态。
     */
    @Test
    fun `一条存疑都没有时页面是空的，但游标仍推到扫过的最后一行`() {
        val rows = (1L..3L).map { row(it, it * 100L) }

        val picked = ReviewWindow.pick(rows, pageLimit = 100, modelMissing = false)

        assertTrue(picked.items.isEmpty())
        assertEquals("扫过就该推：游标停在最后一眼看过的那行", 300L, picked.scannedUntilMs)
        assertFalse(picked.truncated)
    }

    @Test
    fun `一行都没读到时不推游标`() {
        val picked = ReviewWindow.pick(emptyList(), pageLimit = 100, modelMissing = false)

        assertTrue(picked.items.isEmpty())
        assertEquals("没有任何一行被看过，游标一个字都不该动", 0L, picked.scannedUntilMs)
        assertFalse(picked.truncated)
    }

    /**
     * 一窗装不下（多取的第 [ReviewWindow.SCAN_LIMIT]+1 行只用来判「窗后还有」）：
     * 游标只能推到**窗内最后一行**，推过第 1001 行就等于替人把没扫过的全翻篇了。
     */
    @Test
    fun `窗口满时截断，游标只推到窗内最后一行`() {
        val rows = (1L..(ReviewWindow.SCAN_LIMIT + 1L)).map { row(it, it * 10L) }

        val picked = ReviewWindow.pick(rows, pageLimit = 100, modelMissing = false)

        assertTrue(picked.items.isEmpty())
        assertTrue("窗后还有行没扫，必须说截断", picked.truncated)
        assertEquals(
            "第 1001 行不在窗内，游标不许越过它",
            ReviewWindow.SCAN_LIMIT * 10L,
            picked.scannedUntilMs
        )
    }

    /**
     * 存疑多过一页：只列一页，游标停在**最后一条给人看的存疑行**上。
     * 若照旧推到窗口边界，没列出来的那些存疑条目就被永久压在游标下面——
     * 那不是「下次再看」，是「再也看不到」。
     */
    @Test
    fun `存疑多过一页时只列一页，游标停在最后一条给人看的存疑行上`() {
        val rows = (1L..150L).map { row(it, it * 10L, state = FilterRouter.STATE_DOUBT) }

        val picked = ReviewWindow.pick(rows, pageLimit = 100, modelMissing = false)

        assertEquals(100, picked.items.size)
        assertEquals(1000L, picked.scannedUntilMs)
        assertTrue("还有 50 条存疑没列，必须说截断", picked.truncated)
    }

    /**
     * 模型读不到/权重为空时**不筛**，退回今天的行为：这一页就是「自上次复查以来的新增」，
     * 一页装多少看多少，游标推到最后一条给人看的行。把 1000 行窗口套给这条退化路径，
     * 会把 900 条从没展示过的行一次性推过游标。
     */
    @Test
    fun `模型没装时不筛，行为退回今天那一页`() {
        val rows = listOf(row(1, 100), row(2, 200), row(3, 300))

        val picked = ReviewWindow.pick(rows, pageLimit = 2, modelMissing = true)

        assertEquals("不筛：前两条普通新增照列", listOf(1L, 2L), picked.items.map { it.videoId })
        assertEquals("游标推到最后一条列出来的", 200L, picked.scannedUntilMs)
        assertTrue(picked.truncated)
    }

    // ---- 查库取多少行 ----

    /**
     * 取的行数必须跟着「筛不筛」走：筛的时候要取满一窗才谈得上「这一窗看过了」；
     * 不筛的时候多取的 900 行没人会看到，多取一行只为判「窗后还有」。
     * 两条路都各多取一行，那一行**不参与取舍**，只用来判截断。
     */
    @Test
    fun `模型没装时只多取一行，不套千行窗口`() {
        assertEquals(3, ReviewWindow.queryLimit(modelMissing = true, pageLimit = 2))
        assertEquals(ReviewWindow.SCAN_LIMIT + 1, ReviewWindow.queryLimit(modelMissing = false, pageLimit = 2))
    }
}
