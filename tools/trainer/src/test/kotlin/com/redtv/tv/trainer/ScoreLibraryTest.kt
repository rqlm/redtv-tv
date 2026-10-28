package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Q6 全库打分出表。这里只用一张手搓的小权重表，不碰真实模型与真实库：
 * 要钉的是"排序口径、阈值含边界、表里只有不保留的那批"这三件事，与模型成熟度无关。
 */
class ScoreLibraryTest {

    private val model = FilterModel(
        weights = mapOf("t:总裁" to 5.0, "t:契约" to 2.0, "t:英雄" to 0.001),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )

    private fun t(id: Long, title: String, year: String = "2020", type: String = "", desc: String = "") =
        LibraryTitle(id, title, year, type, desc)

    private val titles = listOf(
        t(11, "总裁的契约新娘", "2021", "国产剧"),
        t(12, "总裁与我", "2019", ""),
        t(13, "英雄儿女", "1964", ""),
        t(14, "普通名字甲", "2000", ""),
        t(7, "另一个普通", "2000", "")
    )

    @Test
    fun sortedByScoreDescThenIdAsc() {
        val scored = ScoreLibrary.scoreAll(model, titles)
        assertEquals(
            listOf(11L, 12L, 13L, 7L, 14L),  // 0.999 / 0.993 / 0.5002 / 平分 0.5 时 id 小在前
            scored.map { it.row.id }
        )
        assertTrue(scored.first().score > scored[1].score)
    }

    @Test
    fun droppedIsInclusiveAtThreshold() {
        val scored = ScoreLibrary.scoreAll(model, titles)
        assertEquals(0, ScoreLibrary.dropped(scored, scored.first().score + 0.0001).size)
        assertEquals(1, ScoreLibrary.dropped(scored, scored.first().score).size)
        assertEquals(3, ScoreLibrary.dropped(scored, scored[2].score).size)
        assertEquals(scored.size, ScoreLibrary.dropped(scored, scored.last().score).size)
    }

    @Test
    fun thresholdCountsMatchDroppedSizes() {
        val scored = ScoreLibrary.scoreAll(model, titles)
        val cuts = listOf(0.999, 0.99, 0.6, 0.5)
        val counts = ScoreLibrary.thresholdCounts(scored, cuts)
        // 字面数，不是 `dropped()` 再算一遍：两侧同源的话，dropped 里的 >= 改成 > 也照样绿
        assertEquals(listOf(1, 2, 2, 5), counts.map { it.second })
        assertTrue(counts.map { it.second }.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun reasonIsTheTopWeightedFragment() {
        val scored = ScoreLibrary.scoreAll(model, titles)
        assertEquals("总裁", scored.first().reason)
        assertEquals("", scored.last().reason)
    }

    @Test
    fun tsvCarriesEveryRowIncludingKeptOnes() {
        val r = report(ScoreLibrary.DEFAULT_THRESHOLD)
        val lines = ScoreLibrary.renderTsv(r).trimEnd().lines()
        assertEquals(1 + titles.size, lines.size)
        assertTrue(lines[0].startsWith("id\t"))
        assertTrue(lines[1].startsWith("11\t"))
        assertTrue(lines.any { it.startsWith("14\t") })
    }

    @Test
    fun markdownListsOnlyDroppedRowsAndReportsControl() {
        val r = report(0.9995)
        val md = ScoreLibrary.renderMarkdown(r)
        assertFalse(md.contains("总裁的契约新娘"))
        assertFalse(md.contains("反向对照明细"))
        assertTrue(md.contains("反向对照"))
        assertTrue(md.contains("不保留 **0 部**"))
    }

    @Test
    fun markdownSecondRowAppearsWhenThresholdLowers() {
        val r = report(0.99)
        val md = ScoreLibrary.renderMarkdown(r)
        assertTrue(md.contains("总裁的契约新娘"))
        assertTrue(md.contains("总裁与我"))      // sigmoid(5)=0.99331 ≥ 0.99
        assertFalse(md.contains("英雄儿女"))
        assertTrue(md.contains("反向对照明细"))
        assertTrue(md.contains("总裁的私生子"))   // 墓碑侧同一条码路径，命中就点名
    }

    @Test
    fun emptyLibraryPrintsDashNotNaN() {
        val empty = ScoreLibrary.scoreAll(model, emptyList())
        assertTrue(empty.isEmpty())
        val md = ScoreLibrary.renderMarkdown(
            ScoreReport("库 0 部", "模型 x", ScoreLibrary.DEFAULT_THRESHOLD, empty, empty, ScoreLibrary.BANDS)
        )
        // `100.0 * n / 0` 是 Double 除法，不抛异常、直接印 NaN% —— 所以必须钉住破折号本身，
        // 光断言 "0 部"（标题里就有）会把没有守卫的版本一并放行。
        assertTrue(md, md.contains("占活条目 —"))
        assertFalse(md.contains("NaN"))
        assertFalse(md.contains("Infinity"))
    }

    // ---- Task 7：打分侧接简介 -------------------------------------------------

    /** 双通道小权重表：`t:总裁` 只有题名路能命中，`d:乡下` 只有简介路能命中 */
    private val dualModel = FilterModel(
        weights = mapOf("t:总裁" to 5.0, "d:乡下" to 6.0),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )

    /** 32 个有效字，够 `FilterFeatures.DESC_MIN_CHARS`（30）才会被路由到简介通道 */
    private val synopsis = "乡下出生的少年十岁进城打工，二十年后再回故乡，母亲那间面馆已经关了门。"

    @Test
    fun `带简介的条目走简介通道，分数与命中片段都跟着简介走`() {
        val bare = ScoreLibrary.scoreAll(dualModel, listOf(t(1, "总裁的契约新娘"))).single()
        val withDesc = ScoreLibrary.scoreAll(dualModel, listOf(t(1, "总裁的契约新娘", desc = synopsis))).single()
        assertEquals("简介路只认简介里的片段，命中片段不许还是题名那一片", "乡下", withDesc.reason)
        assertTrue("带简介要按简介打分，分数必须与只喂题名不同：$bare.score vs ${withDesc.score}",
            withDesc.score != bare.score)
        assertTrue(withDesc.score > bare.score)
    }

    @Test
    fun `空简介仍走题名兜底，逐位不变`() {
        val bare = ScoreLibrary.scoreAll(dualModel, listOf(t(1, "总裁的契约新娘", desc = "   "))).single()
        assertEquals("总裁", bare.reason)
        assertEquals(ScoreLibrary.scoreAll(dualModel, listOf(t(1, "总裁的契约新娘"))).single().score,
            bare.score, 1e-12)
    }

    @Test
    fun `口径行要说清分数由简介为主题名兜底算出`() {
        val md = ScoreLibrary.renderMarkdown(report(0.99))
        assertTrue("口径行还在说「只由题名算出」：$md", md.contains("简介为主、题名兜底"))
        assertFalse(md.contains("分数只由**题名**算出"))
    }

    /**
     * 取库那一趟必须把 `description` 读回来：同一题名的两条，一条空简介、一条长简介，
     * 交给随包模型（有 `d:` 权重）后必须打出不同的分，且长简介那条的命中片段来自简介而不是题名。
     */
    @Test
    fun `readTitles 把 description 读回来交给模型`() {
        val db = File(System.getProperty("java.io.tmpdir"), "redtv-score-desc-${System.nanoTime()}.db")
        LibrarySource.connect(db).use { conn ->
            SqliteFixture.create(conn)
            SqliteFixture.insertSite(conn, 1L, "极速")
            SqliteFixture.insertVideo(conn, 21L, "甲乙丙丁戊", "2001", description = "")
            SqliteFixture.insertVideo(conn, 22L, "甲乙丙丁戊", "2001", description = synopsis)
        }
        val out = File(System.getProperty("java.io.tmpdir"), "redtv-score-desc-out-${System.nanoTime()}")
        try {
            val m = Class.forName("com.redtv.tv.trainer.ScoreLibraryKt")
                .getMethod("main", Array<String>::class.java)
            m.invoke(null, arrayOf("--db", db.path, "--out", out.path, "--threshold", "0.90"))
            val rows = File(out, "q6_score_full.tsv").readText(Charsets.UTF_8)
                .trimEnd().lines().drop(1).associate {
                    val c = it.split('\t')
                    c[0] to (c[4] to c[5])
                }
            val bare = rows.getValue("21")
            val described = rows.getValue("22")
            assertNotEquals("同一题名、只有简介不同 ⇒ 分数必须不同（两边都是 ${bare.first} 就是没把简介交给模型）",
                bare.first, described.first)
            assertTrue("长简介那条要给出命中片段：$described", described.second.isNotEmpty())
            assertFalse("命中片段来自题名就说明还在走题名单通道：[${described.second}]",
                "甲乙丙丁戊".contains(described.second))
        } finally {
            db.delete()
            out.deleteRecursively()
        }
    }

    private fun report(threshold: Double) = ScoreReport(
        libraryLabel = "测试库 5 部",
        modelLabel = "测试模型 3 片",
        threshold = threshold,
        scored = ScoreLibrary.scoreAll(model, titles),
        control = ScoreLibrary.scoreAll(model, listOf(t(99, "总裁的私生子", "2022", "港台剧"))),
        thresholds = ScoreLibrary.BANDS
    )
}
