package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分段游标的判断与编解码。钉住的是"一轮采集能不能活过系统那道 600 秒"这件事：
 * 真机实测（雷电 Android 9）一轮 6 源在 200 页上限下要 20 多分钟，被 JobScheduler 每 10 分钟强杀一次，
 * 退避后整轮从第 1 页重来，后面的源永远轮不到。分段是唯一的出路，而分段的账本就在这个对象里。
 *
 * 轮次本身不再有过期时间（用户裁定①）：深采一轮要跨很多段，过期重开等于把铺到底的那几千页白跑。
 */
class CollectRoundTest {

    @Test
    fun `段预算必须留在系统 600 秒限时之内`() {
        // 贴着 600 秒设预算等于把收段时机交给系统：页边界才检查，最后一格的请求重试和写库都在这之后
        assertTrue(CollectRound.SEGMENT_BUDGET_MS < CollectRound.SYSTEM_JOB_LIMIT_MS)
        assertEquals(300_000L, CollectRound.SEGMENT_BUDGET_MS)
    }

    @Test
    fun `预算内继续跑，到线就收段`() {
        assertFalse(CollectRound.outOfBudget(299_999L))
        assertTrue(CollectRound.outOfBudget(300_000L))
        assertTrue(CollectRound.outOfBudget(301_000L))
    }

    @Test
    fun `跑完的源与半成品源都能原样往返`() {
        val state = RoundState(
            startedAt = 1234L,
            done = listOf(
                SiteOutcome(siteId = 1, name = "百度资源", scanned = 4000, newVideos = 21, duplicates = 4, newLines = 390, rejected = 3975, stoppedAtPage = 200),
                SiteOutcome(
                    siteId = 2, name = "火狐资源", scanned = 10, failures = listOf(
                        SiteFailure.Unreachable("分类表拉不到"),
                        SiteFailure.Interrupted(typeId = 5, page = 40, reason = "HTTP 500")
                    ), pageCountUnknown = true
                )
            ),
            pending = PendingSite(3, CollectCursor(3, 1, 88), SiteOutcome(siteId = 3, name = "天堂资源", scanned = 1740, newLines = 12))
        )
        assertEquals(state, RoundStateCodec.decode(RoundStateCodec.encode(state)))
    }

    @Test
    fun `没有半成品的轮次往返后仍是空`() {
        val state = RoundState(startedAt = 9L, done = listOf(SiteOutcome(siteId = 7, name = "量子资源", scanned = 3)), pending = null)
        val back = RoundStateCodec.decode(RoundStateCodec.encode(state))
        assertEquals(state, back)
        assertNull(back?.pending)
    }

    @Test
    fun `空游标读成没有这一轮，不是一条零源记录`() {
        // 返回 null 才会让调用方整轮重开；返回 RoundState(空) 会被当成"这轮一个源都没采到"
        assertNull(RoundStateCodec.decode(null))
        assertNull(RoundStateCodec.decode(""))
        assertNull(RoundStateCodec.decode("   "))
    }

    @Test
    fun `读不懂的游标一律整轮重开，不猜`() {
        val good = RoundStateCodec.encode(RoundState(1L, listOf(SiteOutcome(siteId = 1, name = "a")), null))
        // 头部不是 r、字段数不对、行首认不出、失败行漂在外面：四种散架都要返回 null
        assertNull(RoundStateCodec.decode(good.replace("r\t1", "x\t1")))
        assertNull(RoundStateCodec.decode("r\tnotANumber"))
        assertNull(RoundStateCodec.decode("r\t1\nz\tx"))
        assertNull(RoundStateCodec.decode("r\t1\nf\tU\t-\t-\treason"))
        assertNull(RoundStateCodec.decode(good + "\ns\tshort"))
    }

    @Test
    fun `一轮里出现两个半成品就是账本写花了`() {
        val one = RoundStateCodec.encode(RoundState(1L, emptyList(), PendingSite(2, CollectCursor(2, 1, 5), SiteOutcome(siteId = 2, name = "b"))))
        val doubled = one + "\ns\t3\tc\t0\t0\t0\t0\t0\t-\t0\t0\tp\t1\t9"
        assertNull(RoundStateCodec.decode(doubled))
    }

    @Test
    fun `源名与失败原因里的制表符换行不会把格式拆开`() {
        // 源名和原因都是外来文本：压平后仍能读回，读回的字段是压平过的
        val state = RoundState(
            1L,
            listOf(SiteOutcome(siteId = 1, name = "坏\t源\n名字", failures = listOf(SiteFailure.Unreachable("第一行\n第二行\ttab")))),
            null
        )
        val back = RoundStateCodec.decode(RoundStateCodec.encode(state))
        assertEquals(1, back?.done?.size)
        assertEquals("坏 源 名字", back?.done?.first()?.name)
        assertEquals(SiteFailure.Unreachable("第一行 第二行 tab"), back?.done?.first()?.failures?.single())
    }

    @Test
    fun `触顶页与未知页数在往返里不串味`() {
        val noCap = RoundState(1L, listOf(SiteOutcome(siteId = 1, name = "a", stoppedAtPage = null)), null)
        assertNull(RoundStateCodec.decode(RoundStateCodec.encode(noCap))?.done?.first()?.stoppedAtPage)
        val capped = RoundState(1L, listOf(SiteOutcome(siteId = 1, name = "a", stoppedAtPage = 200, pageCountUnknown = true)), null)
        val back = RoundStateCodec.decode(RoundStateCodec.encode(capped))?.done?.first()
        assertEquals(200, back?.stoppedAtPage)
        assertTrue(back?.pageCountUnknown == true)
    }

    @Test
    fun `源不给条目时间这条要跟着账本走`() {
        // 深采/增量都靠 vod_time，源不给时间等于水位线失效——这一格丢了，下一段就会把重铺当成首次铺底
        val state = RoundState(
            1L,
            listOf(SiteOutcome(siteId = 1, name = "a", noItemTime = true)),
            PendingSite(2, CollectCursor(2, 3, 60), SiteOutcome(siteId = 2, name = "b", noItemTime = true))
        )
        val back = RoundStateCodec.decode(RoundStateCodec.encode(state))
        assertTrue(back?.done?.first()?.noItemTime == true)
        assertTrue(back?.pending?.outcome?.noItemTime == true)
    }

    @Test
    fun `半成品前后两半相加，失败记录不被后半段覆盖`() {
        val firstHalf = SiteOutcome(siteId = 3, name = "天堂资源", scanned = 1000, newVideos = 2, duplicates = 5, newLines = 20, rejected = 900, failures = listOf(SiteFailure.Interrupted(1, 40, "HTTP 500")))
        val secondHalf = SiteOutcome(siteId = 3, name = "天堂资源", scanned = 600, newVideos = 1, duplicates = 3, newLines = 8, rejected = 500, stoppedAtPage = 200)
        val merged = firstHalf.merge(secondHalf)
        assertEquals(1600, merged.scanned)
        assertEquals(3, merged.newVideos)
        assertEquals(28, merged.newLines)
        assertEquals(1400, merged.rejected)
        assertEquals(1, merged.failures.size)
        assertEquals(SiteFailure.Interrupted(1, 40, "HTTP 500"), merged.failures.single())
        assertEquals(200, merged.stoppedAtPage)
        assertFalse(merged.pageCountUnknown)
    }

    @Test
    fun `前半段触过的顶不被后半段洗掉`() {
        // 触顶发生在靠前的分类、预算收段发生在靠后的分类时，两半的顺序就是这样
        val firstHalf = SiteOutcome(siteId = 3, name = "天堂资源", stoppedAtPage = 200)
        val secondHalf = SiteOutcome(siteId = 3, name = "天堂资源", scanned = 600)
        assertEquals(200, firstHalf.merge(secondHalf).stoppedAtPage)
    }

    @Test
    fun `结论只看跑完的源，正在跑的那半段不参与判死`() {
        val state = RoundState(
            startedAt = 1L,
            done = listOf(
                SiteOutcome(siteId = 1, name = "百度资源"),
                SiteOutcome(siteId = 2, name = "devdead", failures = listOf(SiteFailure.Unreachable("分类表拉不到")))
            ),
            pending = PendingSite(3, CollectCursor(3, 1, 20), SiteOutcome(siteId = 3, name = "跑到一半", failures = listOf(SiteFailure.Unreachable("假")))
            )
        )
        // 挂过的源已经落账：整轮结论是 PARTIAL，不被半成品洗白
        assertEquals(CollectVerdict.PARTIAL, state.verdict())
        assertTrue(state.summary().orEmpty().contains("devdead"))
        assertEquals(setOf(1L, 2L), state.doneSiteIds)
    }

    @Test
    fun `全绿的半轮不会有结论行`() {
        val state = RoundState(1L, listOf(SiteOutcome(siteId = 1, name = "a"), SiteOutcome(siteId = 2, name = "b")), null)
        assertEquals(CollectVerdict.ALL_OK, state.verdict())
        assertNull(state.summary())
    }
}
