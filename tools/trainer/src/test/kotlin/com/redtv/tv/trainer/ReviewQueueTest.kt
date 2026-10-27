package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 队列口径（spec §7.2/§7.3）：谁能进来、按什么顺序排、跳过的那条去哪儿 */
class ReviewQueueTest {

    private fun candidate(
        title: String,
        score: Double,
        douban: Boolean = false,
        synopsis: Boolean = false,
        longTitle: Boolean = false,
        createTime: Long = 0L,
        ruled: Verdict? = null,
        live: Boolean = true,
        id: String = title
    ): Candidate {
        val row = VideoRow(
            id = id, title = title, year = "2020", category = "电视剧",
            typeName = "国产剧", sourceName = "极速", description = "一条简介",
            episodeCount = 40, lineCount = 3, createTime = createTime,
            live = live, fromDevice = false
        )
        return Candidate(
            row = row, score = score, reason = "测试",
            evidence = Evidence(douban, synopsis, longTitle), ruled = ruled
        )
    }

    @Test
    fun `高分即使证据齐全也要进队`() {
        val c = candidate("高山下", 0.80, douban = true, synopsis = true)
        assertTrue(ReviewQueue.admitted(c))
    }

    @Test
    fun `低分但证据缺口也要进队`() {
        // 豆瓣没榜、总表没简介、又不是长题名 => 一条证据都没沾上，模型说"红"也不算数
        val c = candidate("低分无名", 0.10)
        assertTrue(ReviewQueue.admitted(c))
    }

    @Test
    fun `低分且证据齐全才不许进队`() {
        val c = candidate(
            "既有榜又有简介", 0.10, douban = true, synopsis = true,
            longTitle = false
        )
        assertFalse(ReviewQueue.admitted(c))
    }

    @Test
    fun `长题名即使有简介也算缺口`() {
        val c = candidate("超长题名", 0.10, douban = true, synopsis = true, longTitle = true)
        assertTrue(c.evidence.gap)
        assertTrue(ReviewQueue.admitted(c))
    }

    @Test
    fun `判死线取到 0_75 本身`() {
        assertEquals(0.75, ReviewQueue.LINE, 1e-9)
        assertTrue(ReviewQueue.admitted(candidate("恰在线", ReviewQueue.LINE)))
        assertFalse(
            ReviewQueue.admitted(
                candidate("差一线", ReviewQueue.LINE - 1e-9, douban = true)
            )
        )
    }

    @Test
    fun `排序先分数再缺口再入库早晚再键`() {
        val lowGap = candidate("低分缺口", 0.10)
        val highNoGap = candidate("高分无缺口", 0.90, douban = true)
        val midGap = candidate("中分缺口", 0.80)
        // 题名的字典序必须和入库序**相反**（乙 U+4E59 > 丙 U+4E19），否则删掉 createTime 这一维
        // 也能靠最后的键序凑出同一个结果——变异 M4 实测就是这么漏的，故特意取这对字。
        val older = candidate("乙入库早", 0.80, createTime = 1L)
        val newer = candidate("丙入库晚", 0.80, createTime = 99L)
        val queue = ReviewQueue.build(listOf(lowGap, highNoGap, midGap, older, newer), emptySet(), emptySet()).queue
        assertEquals(
            listOf("高分无缺口", "中分缺口", "乙入库早", "丙入库晚", "低分缺口"),
            queue.map { it.row.title }
        )
    }

    @Test
    fun `同一分数同一缺口的键序稳定`() {
        val a = candidate("甲", 0.80, id = "1")
        val b = candidate("乙", 0.80, id = "2")
        val first = ReviewQueue.build(listOf(a, b), emptySet(), emptySet()).queue.map { it.row.title }
        val second = ReviewQueue.build(listOf(b, a), emptySet(), emptySet()).queue.map { it.row.title }
        assertEquals(first, second)
    }

    @Test
    fun `已裁与不活的条目不进队但计入 ruled`() {
        val ruled = candidate("裁过了", 0.90, ruled = Verdict.NOTRED)
        val dead = candidate("库里没有", 0.90, live = false)
        val open = candidate("还得看", 0.90)
        val r = ReviewQueue.build(listOf(ruled, dead, open), emptySet(), emptySet())
        assertEquals(listOf("还得看"), r.queue.map { it.row.title })
        assertEquals(1, r.ruled)
    }

    @Test
    fun `跳过的压到队尾但还在队里`() {
        val head = candidate("先跳过我", 0.95)
        val tail = candidate("分数低些", 0.80)
        val r = ReviewQueue.build(listOf(head, tail), setOf(head.row.key), emptySet())
        assertEquals(listOf("分数低些", "先跳过我"), r.queue.map { it.row.title })
        assertEquals(1, r.skipped)
    }

    @Test
    fun `已经掉出队列的不再回来`() {
        val a = candidate("跳过两次", 0.95)
        val r = ReviewQueue.build(listOf(a), setOf(a.row.key), setOf(a.row.key))
        assertTrue(r.queue.isEmpty())
    }

    @Test
    fun `suspects 只数高分那一半`() {
        val high = candidate("高分", 0.95)
        val gap = candidate("缺口", 0.10)
        val r = ReviewQueue.build(listOf(high, gap), emptySet(), emptySet())
        assertEquals(2, r.queue.size)
        assertEquals(1, r.suspects)
    }
}
