package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.Mod1Scorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Q6 全库打分出表。这里只用一个按简介关键词给分的假打分器，不碰真实 ONNX 与真实库：
 * 要钉的是"排序口径（符合度升序）、阈值含边界、表里只有不保留的那批"这三件事。
 */
class ScoreLibraryTest {

    /** 32 个有效字，够 `FilterFeatures.DESC_MIN_CHARS`（30）才会被路由到模型通道 */
    private val longDesc = "乡下出生的少年十岁进城打工，二十年后再回故乡，母亲那间面馆已经关了门。"

    /**
     * 假打分器：按简介里出现的关键词给分，一个都没命中就落 fallback。
     * 键必须写成 `Mod1Text.clean` 不会动的纯中文——它收到的正是清洗后的简介。
     */
    private fun scoring(vararg pairs: Pair<String, Double>, fallback: Double = 0.50): Mod1Scoring =
        Mod1Scoring(
            Mod1Scorer { text -> pairs.firstOrNull { text.contains(it.first) }?.second ?: fallback },
            FilterModel.EMPTY
        )

    private fun t(id: Long, title: String, year: String = "2020", type: String = "", desc: String = longDesc) =
        LibraryTitle(id, title, year, type, desc)

    /** 分数：11=0.05、12=0.20、13=0.85、14 与 7 都落 fallback 0.50（同分时验 id 兜底排序） */
    private val titles = listOf(
        t(11, "总裁的契约新娘", "2021", "国产剧", longDesc + "总裁"),
        t(12, "总裁与我", "2019", "", longDesc + "契约"),
        t(13, "英雄儿女", "1964", "", longDesc + "英雄"),
        t(14, "普通名字甲", "2000", ""),
        t(7, "另一个普通", "2000", "")
    )

    private val judge = scoring("总裁" to 0.05, "契约" to 0.20, "英雄" to 0.85)

    @Test
    fun sortedByScoreAscThenIdAsc() {
        val scored = ScoreLibrary.scoreAll(judge, titles)
        assertEquals(listOf(11L, 12L, 7L, 14L, 13L), scored.map { it.row.id })
        assertTrue(scored.first().score < scored.last().score)
    }

    @Test
    fun droppedIsInclusiveAtThreshold() {
        val scored = ScoreLibrary.scoreAll(judge, titles)
        assertEquals(0, ScoreLibrary.dropped(scored, scored.first().score - 0.0001).size)
        assertEquals(1, ScoreLibrary.dropped(scored, scored.first().score).size)
        assertEquals(4, ScoreLibrary.dropped(scored, 0.50).size)
        assertEquals(scored.size, ScoreLibrary.dropped(scored, scored.last().score).size)
    }

    @Test
    fun thresholdCountsMatchDroppedSizes() {
        val scored = ScoreLibrary.scoreAll(judge, titles)
        val cuts = listOf(0.05, 0.20, 0.50, 0.85)
        val counts = ScoreLibrary.thresholdCounts(scored, cuts)
        // 字面数，不是 `dropped()` 再算一遍：两侧同源的话，dropped 里的 <= 改成 < 也照样绿
        assertEquals(listOf(1, 2, 4, 5), counts.map { it.second })
        assertTrue(counts.map { it.second }.zipWithNext().all { (a, b) -> a <= b })
    }

    @Test
    fun reasonIsNeverFabricated() {
        // 新通道没有片段证据：表里任何一行的"命中片段"都必须是空串，
        // 一旦有值就是拿旧 n-gram 的解释冒充模型输出
        assertTrue(ScoreLibrary.scoreAll(judge, titles).all { it.reason.isEmpty() })
    }

    @Test
    fun tsvCarriesEveryRowIncludingKeptOnes() {
        val r = report(ScoreLibrary.DEFAULT_THRESHOLD)
        val lines = ScoreLibrary.renderTsv(r).trimEnd().lines()
        assertEquals(1 + titles.size, lines.size)
        assertTrue(lines[0].startsWith("id\t"))
        assertTrue(lines[1].startsWith("11\t"))
        assertTrue(lines.any { it.startsWith("13\t") })
    }

    @Test
    fun markdownListsOnlyDroppedRowsAndReportsControl() {
        val r = report(0.0499)
        val md = ScoreLibrary.renderMarkdown(r)
        assertFalse(md.contains("总裁的契约新娘"))
        assertFalse(md.contains("反向对照明细"))
        assertTrue(md.contains("反向对照"))
        assertTrue(md.contains("不保留 **0 部**"))
    }

    @Test
    fun markdownSecondRowAppearsWhenThresholdRaises() {
        val r = report(0.20)
        val md = ScoreLibrary.renderMarkdown(r)
        assertTrue(md.contains("总裁的契约新娘"))
        assertTrue(md.contains("总裁与我"))
        assertFalse(md.contains("英雄儿女"))
        assertTrue(md.contains("反向对照明细"))
        assertTrue(md.contains("总裁的私生子"))   // 墓碑侧同一条码路径，命中就点名
    }

    @Test
    fun emptyLibraryPrintsDashNotNaN() {
        val empty = ScoreLibrary.scoreAll(judge, emptyList())
        assertTrue(empty.isEmpty())
        val md = ScoreLibrary.renderMarkdown(
            ScoreReport("库 0 部", "模型 x", ScoreLibrary.DEFAULT_THRESHOLD, empty, empty, ScoreLibrary.BANDS)
        )
        // `100.0 * n / 0` 是 Double 除法，不抛异常、直接印 NaN% —— 所以必须钉住破折号本身
        assertTrue(md, md.contains("占活条目 —"))
        assertFalse(md.contains("NaN"))
        assertFalse(md.contains("Infinity"))
    }

    @Test
    fun `短简介退回旧题名通道，分数按 1 减非红置信度`() {
        // 旧模型在题名上命中「总裁」；简介只有 4 个字，走不到模型通道
        val legacy = FilterModel(mapOf("t:总裁" to 5.0), blockThreshold = FilterModel.DISABLED_THRESHOLD)
        val s = ScoreLibrary.scoreAll(Mod1Scoring(null, legacy), listOf(t(1, "总裁的契约新娘", desc = "乡下少女")))
            .single()
        assertEquals(1.0 - 1.0 / (1.0 + Math.exp(-5.0)), s.score, 1e-9)
    }

    @Test
    fun `口径行要说清分数是模型的符合度`() {
        val md = ScoreLibrary.renderMarkdown(report(0.20))
        assertTrue("口径行还在说旧 n-gram：$md", md.contains("符合度"))
        assertFalse(md.contains("非红置信度"))
    }

    /**
     * 真模型冒烟：同一题名的两条，一条空简介、一条长简介，交随包 ONNX 后必须打出不同的分。
     * 一旦 `readTitles` 没把 description 读回来，两条会一模一样。
     */
    @Test
    fun `readTitles 把 description 读回来交给模型`() {
        val db = File(System.getProperty("java.io.tmpdir"), "redtv-score-desc-${System.nanoTime()}.db")
        LibrarySource.connect(db).use { conn ->
            SqliteFixture.create(conn)
            SqliteFixture.insertSite(conn, 1L, "极速")
            SqliteFixture.insertVideo(conn, 21L, "甲乙丙丁戊", "2001", description = "")
            SqliteFixture.insertVideo(conn, 22L, "甲乙丙丁戊", "2001", description = longDesc)
        }
        val out = File(System.getProperty("java.io.tmpdir"), "redtv-score-desc-out-${System.nanoTime()}")
        try {
            val m = Class.forName("com.redtv.tv.trainer.ScoreLibraryKt")
                .getMethod("main", Array<String>::class.java)
            m.invoke(null, arrayOf("--db", db.path, "--out", out.path, "--threshold", "0.25"))
            val rows = File(out, "q6_score_full.tsv").readText(Charsets.UTF_8)
                .trimEnd().lines().drop(1).associate {
                    val c = it.split('\t')
                    c[0] to c[4]
                }
            assertEquals(2, rows.size)
            assertNotEquals(
                "同一题名、只有简介不同 ⇒ 分数必须不同（两边都是 ${rows.getValue("21")} 就是没把简介交给模型）",
                rows.getValue("21"), rows.getValue("22")
            )
            // I-1：模型身份行说的必须是**实际在打分的那个模型**。随包 ONNX 就位时，
            // 这一行只印旧 n-gram 的 md5/片数，就等于让读表人把兜底通道的身份当成打分模型的身份。
            val modelLine = File(out, "q6_review_table.md").readText(Charsets.UTF_8)
                .lines().first { it.startsWith("- 模型：") }
            assertTrue("身份行要点出实际打分的 ONNX：$modelLine",
                modelLine.contains("model_int8.onnx") && modelLine.contains("INT8 ELECTRA"))
            assertTrue("旧 n-gram 只能在身份行里以「兜底通道」的身份出现：$modelLine",
                modelLine.contains("题名兜底通道"))
        } finally {
            db.delete()
            out.deleteRecursively()
        }
    }

    private fun report(threshold: Double) = ScoreReport(
        libraryLabel = "测试库 5 部",
        modelLabel = "测试模型",
        threshold = threshold,
        scored = ScoreLibrary.scoreAll(judge, titles),
        control = ScoreLibrary.scoreAll(judge, listOf(t(99, "总裁的私生子", "2022", "港台剧", longDesc + "总裁"))),
        thresholds = ScoreLibrary.BANDS
    )
}
