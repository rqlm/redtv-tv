package com.redtv.tv.core.data

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 采后复查页「只列模型存疑项」的两个纯函数：判据（[ReviewItemDto.doubtful]）与扫描窗口（[ReviewWindow.pick]）。
 *
 * 判据的出处是 PC 端 `tools/trainer` 的 `ReviewQueue.admitted`（spec §7.2）：
 * **模型分到线，或者证据有缺口**，任一成立就算存疑。两边各写一份枚举是因为 trainer 与 app 不共享代码，
 * [ReviewItemDto.DOUBT_LINE] 的注释指回 `ReviewQueue.LINE`，改一处必须两处一起动
 * （trainer 侧 `ReviewQueueTest` 钉住它自己那份）。
 */
class ReviewDoubtWindowTest {

    private fun row(
        id: Long,
        at: Long,
        score: Double = 0.5,
        douban: Boolean = true,
        synopsis: Boolean = true,
        title: String = "剧$id"
    ) = ReviewItemDto(
        videoId = id,
        title = title,
        collectedAt = at,
        doubanListed = douban,
        synopsisListed = synopsis,
        notRedScore = score
    )

    // ---- 判据 ----

    @Test
    fun `模型分到线才算存疑：0_7499 不算，0_75 算`() {
        assertFalse("0.7499 差一点点就够线，够线前的都不该列", row(1, 1, score = 0.7499).doubtful)
        assertTrue("0.75 就是线本身：>= 而不是 >", row(2, 1, score = 0.75).doubtful)
        assertEquals(0.75, ReviewItemDto.DOUBT_LINE, 1e-9)
    }

    @Test
    fun `证据缺口单独就是存疑：模型说不像红也照列`() {
        assertTrue(
            "豆瓣两份证据都缺，模型再怎么说像红也还是没人核过",
            row(1, 1, score = 0.5, douban = false, synopsis = false).doubtful
        )
        assertTrue(
            "题名长得不像剧名（FILTER-F4a），证据齐全也照样标红",
            row(2, 1, score = 0.5, title = "携女和离我转身嫁给大将军").doubtful
        )
    }

    @Test
    fun `只有一份豆瓣证据也算齐全，不因此进复查页`() {
        assertFalse(
            "片单与简介总表是两份独立证据：缺一份不等于「两份都查不到」，PC 端 gap 同样是两份全缺才成立",
            row(1, 1, score = 0.5, douban = true, synopsis = false).doubtful
        )
        assertFalse(
            "反过来也一样：总表有、片单没有，仍是证据齐全",
            row(2, 1, score = 0.5, douban = false, synopsis = true).doubtful
        )
    }

    @Test
    fun `模型没打分但证据齐全不算存疑`() {
        assertFalse(
            "UNSCORED 是「没算」不是「算了一半」：证据齐全时它就是今天那种普通新增",
            row(1, 1, score = FilterModel.UNSCORED).doubtful
        )
    }

    // ---- 扫描窗口 ----

    @Test
    fun `窗口里只给存疑的那些，其余只是被看过`() {
        val rows = listOf(row(1, 100), row(2, 200, score = 0.9), row(3, 300))

        val picked = ReviewWindow.pick(rows, pageLimit = 100, modelMissing = false)

        assertEquals("只有第 2 条够线", listOf(2L), picked.items.map { it.videoId })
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
        val rows = (1L..150L).map { row(it, it * 10L, score = 0.9) }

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
