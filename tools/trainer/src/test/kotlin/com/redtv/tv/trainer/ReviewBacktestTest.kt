package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.Mod1Scorer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReviewBacktestTest {
    @get:Rule val temp = TemporaryFolder()

    private val legacy = FilterModel(mapOf("d:旧词" to 2.0, "t:总裁" to 3.0), 1.01)

    private fun video(id: Int, title: String, source: String = "甲站", description: String = "情节".repeat(15)) =
        VideoRow(id.toString(), title, "2026", "", "", source, description, 1, 1, id.toLong(), true, true)

    private fun session(
        rows: List<VideoRow>,
        scoring: Mod1Scoring,
        history: Map<String, Verdict> = emptyMap(),
        gaps: Set<String> = emptySet()
    ): ReviewSession {
        var ledger = history.entries.joinToString("\n") { (title, verdict) ->
            "E\t1\t$title\t2026\t未比\t${verdict.wire}\t\t2026-12-01"
        }
        var table = ReviewPurgeTable.derive(ReviewLedger.negativesOf(ReviewLedger.parse(ledger)))
        return ReviewSession(
            scoring, rows, EvidenceIndex(emptyMap(), rows.filter { it.title !in gaps }
                .map { EvidenceIndex.normalize(it.title) }.toSet()),
            Writers({ ledger }, { ledger = it }, { table }, { table = it }, { PurgeOutcome.Purged }),
            { emptySet() }, emptySet(), emptySet(), { ReviewGate.GREEN }, { "2026-12-29T10:00" }
        )
    }

    private val result = Retrain.Result(
        "stamp", "backup", Retrain.Gate.NONE, false, "", "before", "after",
        null, null, null, 0, null, null, null, 0, 1, 1
    )

    // 与 /retrain 共用渲染入口，不开端口，不触发训练。
    private fun page(s: ReviewSession) = ReviewServer(s).render(null, result)

    private fun counts(html: String, channel: String, source: String, scope: String): List<String> {
        val rows = Regex("<tr>(.*?)</tr>").findAll(html).map { row ->
            Regex("<td>(.*?)</td>").findAll(row.value).map { it.groupValues[1] }.toList()
        }.toList()
        val key = listOf(channel, source, scope)
        val match = rows.singleOrNull { it.take(3) == key }
        assertTrue("没有唯一分组 $key，实测 $rows", match != null)
        return match!!.drop(3)
    }

    @Test
    fun `四门仅报告旧词表且缺主模型时显示实际回退和载入时的身份`() {
        val root = temp.newFolder()
        val model = File(root, PATH_MODEL).apply {
            parentFile.mkdirs()
            writeText("model_version=2\n--- weights ---\nd:旧词\t2.0\nt:总裁\t3.0\n")
        }
        val vocab = File(root, Mod1Scoring.PATH_VOCAB).apply { parentFile.mkdirs(); writeText("abc") }
        val s = session(listOf(video(1, "甲")), Mod1Scoring.load(root))
        val original = md5(model.readBytes())
        model.writeText("changed")
        vocab.writeText("changed")
        val html = page(s)
        assertTrue(html.contains("filter_model.txt 版本 2") && html.contains(original))
        assertTrue(html.contains("四道门槛") && html.contains("未重训 ONNX"))
        assertTrue(html.contains("ONNX 未加载") && html.contains("回退"))
        assertTrue(html.contains("vocab.txt") && html.contains("900150983cd24fb0d6963f7d28e17f72"))
        assertTrue(html.contains("before") && html.contains("after"))
        assertFalse(html.contains("ONNX 简介</td>"))
        assertFalse(ReviewServer(s).render(null).contains("vocab.txt"))
    }

    @Test
    fun `词汇表缺失时保留ONNX文件指纹并明确回测状态只对应保留的旧词表`() {
        val root = temp.newFolder()
        File(root, Mod1Scoring.PATH_ONNX).apply { parentFile.mkdirs(); writeText("abc") }
        val s = session(listOf(video(1, "甲")), Mod1Scoring.load(root))
        val html = page(s)
        assertTrue(html.contains("model_int8.onnx MD5 <code>900150983cd24fb0d6963f7d28e17f72"))
        assertTrue(html.contains("ONNX 未加载") && html.contains("vocab.txt MD5 <code>不可用"))
        assertEquals(listOf("1", "—", "—", "0", "1", "1", "0"), counts(html, "未打分", "甲站", "未裁"))
        assertTrue(html.contains("保留的旧词表 · 最近一次回测 绿"))
        assertTrue(html.contains("候选模型须单独验收"))
    }

    @Test
    fun `旧词表阈值变化不当作实际入队出队`() {
        val s = session(listOf(video(1, "高分")), Mod1Scoring(Mod1Scorer { 0.99 }, legacy))
        val deltas = Retrain.Deltas(1, 1, listOf("新命中"), listOf("旧命中"), emptyList(), 0, 0)
        val html = ReviewServer(s).render(null, result.copy(deltas = deltas))
        assertTrue(html.contains("新命中") && html.contains("旧命中") && html.contains("当前需复核 0 条"))
        assertFalse(html.contains("因模型新入队") || html.contains("因模型出队"))
        assertTrue(s.queue().isEmpty())
    }

    @Test
    fun `按实际通道与来源统计三态边界且仅用明确的红与非红裁决`() {
        val labels = linkedMapOf(
            "低分" to Verdict.KEEP, "高分" to Verdict.NOTRED, "中分" to Verdict.NOTRED,
            "红退" to Verdict.RED_REJECT, "形态" to Verdict.FORM_REJECT, "错配" to Verdict.WRONG_WORK
        )
        val rows = labels.keys.mapIndexed { i, title -> video(i + 1, title, description = title + "情节".repeat(15)) } +
            video(7, "中间", "乙站") + video(8, "总裁", description = "短".repeat(29)) +
            video(9, "回落", description = "旧词".repeat(15)) + video(10, "无效", description = "无效".repeat(15))
        val scorer = Mod1Scorer {
            when (it.take(2)) {
                "低分" -> 0.25
                "中分" -> 0.84999
                "情节" -> 0.25001
                "旧词" -> null
                "无效" -> Double.NaN
                else -> 0.85
            }
        }
        val s = session(rows, Mod1Scoring(scorer, legacy),
            labels + mapOf("总裁" to Verdict.KEEP, "回落" to Verdict.NOTRED, "无效" to Verdict.KEEP))
        val html = page(s)
        // 条目，误放/notred，误杀/keep，模型待确认，开局需复核，当前需复核，本轮实际裁决键。
        assertEquals(listOf("6", "1/2", "1/1", "1", "0", "0", "0"), counts(html, "ONNX 简介", "甲站", "历史"))
        assertEquals(listOf("1", "—", "—", "1", "0", "0", "0"), counts(html, "ONNX 简介", "乙站", "未裁"))
        // 旧词表即使低分也不拦停。旧简介与 ONNX 同为 SYNOPSIS，不能混为一路。
        assertEquals(listOf("1", "—", "0/1", "0", "0", "0", "0"), counts(html, "旧词表题名", "甲站", "历史"))
        assertEquals(listOf("1", "1/1", "—", "0", "0", "0", "0"), counts(html, "旧词表简介", "甲站", "历史"))
        assertEquals(listOf("1", "—", "—", "0", "0", "0", "0"), counts(html, "未打分", "甲站", "历史"))
    }

    @Test
    fun `证据缺口与低分按开局入队条件统计且不重打不改队`() {
        var calls = 0
        val scoring = Mod1Scoring(Mod1Scorer { calls++; if (it.startsWith("低")) 0.1 else 0.99 }, legacy)
        val rows = listOf(video(1, "高分缺口"), video(2, "低分", description = "低".repeat(30)),
            video(3, "高分齐全"), video(4, "墓碑").copy(live = false))
        val s = session(rows, scoring, gaps = setOf("高分缺口", "墓碑"))
        assertEquals(listOf("2", "1"), s.queue().map { it.row.id })
        val before = calls
        val html = page(s)
        assertEquals(listOf("3", "—", "—", "0", "2", "2", "0"), counts(html, "ONNX 简介", "甲站", "未裁"))
        assertEquals(listOf("2", "1"), s.queue().map { it.row.id })
        assertEquals(before, calls)

        assertTrue(s.actKey("1") is Outcome.Advanced)
        assertTrue(s.actKey("1") is Outcome.Advanced)
        assertTrue(s.pullBack(rows.first().key) is Outcome.Advanced)
        assertTrue(s.actKey("2") is Outcome.NeedConfirm)
        assertTrue(s.confirm() is Outcome.Advanced)
        val after = page(s)
        assertEquals(listOf("2", "1/1", "1/1", "0", "2", "0", "2"), counts(after, "ONNX 简介", "甲站", "本轮"))
        assertTrue(after.contains("开局需复核 2 条") && after.contains("当前需复核 0 条"))
        assertTrue(after.contains("本轮人工裁决 2 部") && after.contains("模型待确认 0 条"))
        assertEquals(before, calls)
        assertTrue(s.queue().isEmpty())
    }

    @Test
    fun `同键两条活行按各自来源记录开局与当前入队量`() {
        val rows = listOf(video(1, "同名"), video(2, "同名", "乙站", "低".repeat(30)))
        val s = session(rows, Mod1Scoring(Mod1Scorer { if (it.startsWith("低")) 0.1 else 0.99 }, legacy))
        assertEquals(listOf("2"), s.queue().map { it.row.id })
        val before = page(s)
        assertEquals(listOf("1", "—", "—", "0", "0", "0", "0"), counts(before, "ONNX 简介", "甲站", "未裁"))
        assertEquals(listOf("1", "—", "—", "0", "1", "1", "0"), counts(before, "ONNX 简介", "乙站", "未裁"))
        assertTrue(s.actKey("1") is Outcome.Advanced)
        val after = page(s)
        assertEquals(listOf("1", "—", "0/1", "0", "0", "0", "0"), counts(after, "ONNX 简介", "甲站", "本轮"))
        assertEquals(listOf("1", "—", "1/1", "0", "1", "0", "1"), counts(after, "ONNX 简介", "乙站", "本轮"))
        assertTrue(s.queue().isEmpty())
    }

    @Test
    fun `同键跨通道均入队但人工量只归最后一次裁决的卡片`() {
        val rows = listOf(video(1, "同片", description = "低".repeat(30)), video(2, "同片", "乙站", "短"))
        val s = session(rows, Mod1Scoring(Mod1Scorer { 0.1 }, legacy), gaps = setOf("同片"))
        assertEquals(listOf("1", "2"), s.queue().map { it.row.id })
        val before = page(s)
        assertEquals(listOf("1", "—", "—", "0", "1", "1", "0"), counts(before, "旧词表题名", "乙站", "未裁"))
        assertTrue(s.actKey("1") is Outcome.Advanced)
        assertTrue(s.pullBack(rows.first().key) is Outcome.Advanced)
        assertEquals("2", s.current()!!.row.id)
        assertTrue(s.actKey("2") is Outcome.NeedConfirm)
        assertTrue(s.confirm() is Outcome.Advanced)
        val after = page(s)
        assertEquals(listOf("1", "0/1", "—", "0", "1", "0", "0"), counts(after, "ONNX 简介", "甲站", "本轮"))
        assertEquals(listOf("1", "1/1", "—", "0", "1", "0", "1"), counts(after, "旧词表题名", "乙站", "本轮"))
        assertTrue(after.contains("本轮人工裁决 1 部") && after.contains("活条目覆盖 1 部，未覆盖 0 部"))
        assertTrue(after.contains("开局需复核 2 条") && after.contains("当前需复核 0 条"))
    }

    @Test
    fun `快照重复引用同一活行也只计一部人工裁决`() {
        val row = video(1, "同片")
        val s = session(listOf(row, row), Mod1Scoring(Mod1Scorer { 0.1 }, legacy))
        assertTrue(s.actKey("1") is Outcome.Advanced)
        val html = page(s)
        assertEquals(listOf("2", "—", "2/2", "0", "2", "0", "1"), counts(html, "ONNX 简介", "甲站", "本轮"))
        assertTrue(html.contains("活条目覆盖 1 部，未覆盖 0 部"))
    }

    @Test
    fun `拉回历史重裁和墓碑都计入人工总量且区分活条目覆盖`() {
        val live = video(1, "已裁")
        val tomb = video(2, "旧墓碑").copy(live = false)
        val s = session(listOf(live, tomb), Mod1Scoring(Mod1Scorer { 0.88 }, legacy),
            mapOf("已裁" to Verdict.WRONG_WORK))
        for (row in listOf(live, tomb)) {
            assertTrue(s.pullBack(row.key) is Outcome.Advanced)
            assertTrue(s.actKey("1") is Outcome.Advanced)
        }
        assertEquals(2, s.batchSnapshot().size)
        val html = page(s)
        assertTrue(html.contains("本轮人工裁决 2 部") && html.contains("活条目覆盖 1 部，未覆盖 1 部"))
        assertEquals(listOf("1", "—", "0/1", "0", "0", "0", "1"), counts(html, "ONNX 简介", "甲站", "本轮"))
        assertFalse(html.contains("旧墓碑"))
    }

    @Test
    fun `已裁高分冲突只作优先提示且来源和标题转义`() {
        val title = "冲突<b>"
        val s = session(listOf(video(1, title, "站点<&>")), Mod1Scoring(Mod1Scorer { 0.99 }, legacy),
            mapOf(title to Verdict.NOTRED))
        val html = page(s)
        assertTrue(html.contains("优先核查") && html.contains("冲突&lt;b&gt;") && html.contains("站点&lt;&amp;&gt;"))
        assertFalse(html.contains(title) || html.contains("站点<&>"))
        assertTrue(s.queue().isEmpty())
        assertTrue(s.batchSnapshot().isEmpty())
    }
}
