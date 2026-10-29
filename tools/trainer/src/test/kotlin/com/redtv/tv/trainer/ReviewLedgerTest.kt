package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 台账 = 唯一裁决依据（spec §9.1/§9.2）：一行都不能含糊 */
class ReviewLedgerTest {

    private fun rowLine(
        title: String,
        verdict: String,
        year: String = "2020",
        note: String = "看过简介",
        at: String = "2026-10-26T10:00",
        id: String = "12",
        syn: String = ReviewLedger.SYN_UNCHECKED
    ) = listOf(ReviewLedger.POOL, id, title, year, syn, verdict, note, at).joinToString("\t")

    private fun candidate(title: String) = Candidate(
        VideoRow("asset:12", title, "2020", "电视剧", "国产剧", "极速", "简介",
            40, 3, 0L, true, false),
        0.8, "高分", Evidence(false, false, false), null
    )

    // 默认「不留」：本工具绝大多数写入就是这一种，调用点漏写参数时不该编译不过去
    private fun intent(
        title: String,
        verdict: Verdict = Verdict.NOTRED,
        note: String = "裁",
        at: String = "2026-10-26T11:00"
    ) = ReviewLedger.intentOf(candidate(title), verdict, note, at)

    @Test
    fun `表头注释与空行不计数但真实行号是 1 基`() {
        val text = "# 标注表\npool\tid\ttitle\tyear\tsynmatch\tverdict\tnote\tlabeled_at\n\n" +
            rowLine("战争风云", "notred") + "\n"
        val rows = ReviewLedger.parse(text)
        assertEquals(1, rows.size)
        // 1 基整份文本行号：1=注释 2=表头 3=空行 4=这条数据
        assertEquals(4, rows.first().lineNo)
    }

    @Test
    fun `一行八列原样往返`() {
        val line = rowLine("战争风云", "notred", note = "简介通篇是民国")
        val parsed = ReviewLedger.parse(line + "\n").first()
        assertEquals(line, ReviewLedger.render(parsed))
    }

    @Test
    fun `年份缺失列仍要占位`() {
        val line = rowLine("无年份", "keep", year = "")
        val parsed = ReviewLedger.parse(line + "\n").first()
        assertEquals("", parsed.year)
        assertEquals(mergeKey("无年份", null), parsed.key)
    }

    @Test
    fun `缺列直接报错并指出行号`() {
        // 缺的必须只差一列（7 列）：给 5 列的话，判据漂到 ">=6" 也照样报错，测不出这一维
        val text = rowLine("齐的", "keep") + "\n" +
            listOf("E", "3", "缺列的", "2020", "未比", "keep", "备注").joinToString("\t") + "\n"
        val e = runCatching { ReviewLedger.parse(text) }.exceptionOrNull()
        assertTrue("应该报缺列，实际：${e?.message}", e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("第 2 行"))
        assertTrue(e.message!!.contains("8 列"))
    }

    @Test
    fun `题名归一为空是坏行哪怕裁决是留`() {
        val e = runCatching { ReviewLedger.parse(rowLine("《》", "keep") + "\n") }.exceptionOrNull()
        assertTrue("空题名必须报错", e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("题名归一后为空"))
    }

    @Test
    fun `认不出的裁决是坏行不是静默跳过`() {
        val e = runCatching { ReviewLedger.parse(rowLine("拼错了", "not-red") + "\n") }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("not-red"))
    }

    @Test
    fun `新裁决追加到末尾`() {
        val text = rowLine("已有的一条", "keep") + "\n"
        val out = ReviewLedger.upsert(text, intent("新裁的")) as LedgerOutcome.Written
        assertTrue(out.appended)
        assertEquals(2, out.lineNo)
        val rows = ReviewLedger.parse(out.text)
        assertEquals(listOf("已有的一条", "新裁的"), rows.map { it.title })
        assertEquals(Verdict.NOTRED, rows.last().verdict)
    }

    @Test
    fun `同键同裁决不动台账`() {
        val text = rowLine("战争风云", "notred", at = "2026-10-12T09:00") + "\n"
        val out = ReviewLedger.upsert(text, intent("战争风云", Verdict.NOTRED))
        assertEquals(LedgerOutcome.AlreadyRuled, out)
    }

    @Test
    fun `改裁决就地改写并留下原判痕迹`() {
        val text = rowLine("战争风云", "notred", note = "简介通篇民国", at = "2026-10-12T09:00") + "\n" +
            rowLine("别的一条", "keep") + "\n"
        val out = ReviewLedger.upsert(text, intent("战争风云", Verdict.KEEP, note = "重看确认是红色"))
            as LedgerOutcome.Written
        assertFalse("改写不是追加", out.appended)
        assertEquals(1, out.lineNo)
        val changed = ReviewLedger.parse(out.text).first()
        assertEquals(Verdict.KEEP, changed.verdict)
        assertEquals("12", changed.id)
        assertTrue(changed.note.startsWith("原判 notred 2026-10-12T09:00 → "))
        assertTrue(changed.note.contains("简介通篇民国"))
        assertTrue(changed.note.contains("重裁: 重看确认是红色"))
        assertEquals("别的一条", ReviewLedger.parse(out.text).last().title)
    }

    @Test
    fun `反复重裁不叠原判链`() {
        val one = rowLine("战争风云", "notred", note = "初判", at = "2026-10-12T09:00") + "\n"
        val two = (ReviewLedger.upsert(one, intent("战争风云", Verdict.KEEP, at = "2026-10-26T11:00"))
            as LedgerOutcome.Written).text
        val three = (ReviewLedger.upsert(
            two, intent("战争风云", Verdict.NOTRED, note = "又改了", at = "2026-10-26T12:00")
        ) as LedgerOutcome.Written).text
        val note = ReviewLedger.parse(three).first().note
        assertEquals(1, Regex("原判 ").findAll(note).count())
        assertFalse(note.contains("原判 notred 2026-10-12T09:00 → 原判"))
    }

    @Test
    fun `同键两行拒绝写而不是挑一条`() {
        val text = rowLine("重名的", "keep", id = "1") + "\n" + rowLine("重名的", "notred", id = "2") + "\n"
        val out = ReviewLedger.upsert(text, intent("重名的", Verdict.NOTRED))
        assertTrue("应该拒绝写，实际：$out", out is LedgerOutcome.DuplicateRows)
        assertEquals(listOf(1, 2), (out as LedgerOutcome.DuplicateRows).lineNos)
    }

    @Test
    fun `note 里的制表符与换行一律压成空格`() {
        val squeezed = ReviewLedger.squeeze("有\t制表\n有\r回车 空格  ")
        assertFalse(squeezed.any { it == '\t' || it == '\n' || it == '\r' })
        assertEquals("有 制表 有 回车 空格", squeezed)
    }

    @Test
    fun `note 超长被截到上限`() {
        val long = "很".repeat(ReviewLedger.NOTE_MAX + 200)
        val line = ReviewLedger.render(intent("超长备注", Verdict.NOTRED, note = long))
        val note = line.split('\t')[6]
        assertTrue(note.length <= ReviewLedger.NOTE_MAX)
        assertTrue(note.endsWith("…"))
    }

    @Test
    fun `进教材的三种裁决 wire 串与 TrainingCorpus 逐字一致`() {
        // 教材侧认的是这几个串；这里漂一个字，重训就会把该进教材的漏掉。
        // form-reject / wrong-work 刻意不在 TrainingCorpus 里（它们进台账不进教材分母），故不纳入本断言
        val corpus = trainerRepoFile(
            "tools/trainer/src/main/kotlin/com/redtv/tv/trainer/TrainingCorpus.kt"
        ).readText()
        listOf(Verdict.NOTRED, Verdict.RED_REJECT, Verdict.KEEP).forEach {
            assertTrue("${it.wire} 不在 TrainingCorpus 里", corpus.contains("\"${it.wire}\""))
        }
    }

    @Test
    fun `五种裁决都能被台账认下来`() {
        // 台账比教材宽：现行 labels.tsv 里就有 55 条 form-reject、11 条 wrong-work，
        // 台账若只吃三种，读真实台账会当场崩
        val wires = listOf("keep", "notred", "red-reject", "form-reject", "wrong-work")
        val rows = ReviewLedger.parse(wires.joinToString("\n") { rowLine("片$it", it) } + "\n")
        assertEquals(wires, rows.map { it.verdict.wire })
    }

    @Test
    fun `真实台账整份解析得过`() {
        val rows = ReviewLedger.parse(trainerRepoFile(
            "docs/superpowers/specs/evidence/2026-10-12-mod1/labels.tsv"
        ).readText())
        assertTrue("读不到数据行：${rows.size}", rows.isNotEmpty())
        assertEquals(rows.size, rows.map { it.lineNo }.distinct().size)
        assertTrue(rows.all { it.lineNo > 6 })
    }

    @Test
    fun `末列为空是占位不是缺列`() {
        val line = listOf(ReviewLedger.POOL, "9", "空时间戳的", "2020", "未比", "notred", "裁", "").joinToString("\t")
        val rows = ReviewLedger.parse(line + "\n")
        assertEquals(1, rows.size)
        assertEquals("", rows.first().labeledAt)
    }

    @Test
    fun `negativesOf 只吐三种不留`() {
        val text = listOf(
            rowLine("一", "notred"), rowLine("二", "keep"), rowLine("三", "red-reject"),
            rowLine("四", "form-reject"), rowLine("五", "wrong-work")
        ).joinToString("\n") + "\n"
        val neg = ReviewLedger.negativesOf(ReviewLedger.parse(text)).map { it.title }
        assertEquals(listOf("一", "三", "四"), neg)
    }

    @Test
    fun `留痕链超长时丢最旧一跳且最新一跳逐字在场`() {
        var text = rowLine("战争风云", "notred", note = "甲".repeat(150)) + "\n"
        listOf("乙" to Verdict.KEEP, "丙" to Verdict.NOTRED, "丁" to Verdict.KEEP).forEach { (c, v) ->
            text = (ReviewLedger.upsert(text, intent("战争风云", v, c.repeat(150)))
                as LedgerOutcome.Written).text
        }
        val note = ReviewLedger.parse(text).first().note
        assertTrue("最新一跳必须逐字在场：$note", note.contains("丁".repeat(150)))
        assertFalse("最旧的「甲」跳要被折叠掉：$note", note.contains("甲".repeat(150)))
        assertTrue("要留下折叠痕迹：$note", note.contains("更早"))
        assertTrue("note 仍要 <= NOTE_MAX，实测 ${note.length}", note.length <= ReviewLedger.NOTE_MAX)
        assertEquals(1, Regex("原判 ").findAll(note).count())
    }

    @Test
    fun `预算够的时候一个字都不许折叠`() {
        val text = rowLine("战争风云", "notred", note = "简介通篇是民国", at = "2026-10-12T09:00") + "\n"
        val note = ReviewLedger.parse(
            (ReviewLedger.upsert(text, intent("战争风云", Verdict.KEEP, note = "重看确认是红色"))
                as LedgerOutcome.Written).text
        ).first().note
        assertFalse("没超预算就别乱折叠：$note", note.contains("更早"))
        assertTrue(note.contains("简介通篇是民国"))
        assertTrue("最新一跳要落在末尾：$note", note.endsWith("重裁: 重看确认是红色"))
    }

    @Test
    fun `连最新一跳自身都放不下时只截它自己的尾部`() {
        val text = rowLine("战争风云", "notred", note = "甲".repeat(490)) + "\n"
        val note = ReviewLedger.parse(
            (ReviewLedger.upsert(text, intent("战争风云", Verdict.KEEP, note = "乙".repeat(480)))
                as LedgerOutcome.Written).text
        ).first().note
        assertTrue("改判标记必须在场：$note", note.startsWith("原判 notred "))
        assertTrue("最新一跳的前缀必须在场：$note", note.contains("乙".repeat(50)))
        assertTrue("整条仍要 <= NOTE_MAX，实测 ${note.length}", note.length <= ReviewLedger.NOTE_MAX)
        assertTrue("截断要留省略号：$note", note.endsWith("…"))
    }

    @Test
    fun `折叠后原判标记仍然只有一处且改判链不断`() {
        var text = rowLine("战争风云", "notred", note = "甲".repeat(400)) + "\n"
        repeat(6) { i ->
            val v = if (i % 2 == 0) Verdict.KEEP else Verdict.NOTRED
            text = (ReviewLedger.upsert(text, intent("战争风云", v, "段$i".padEnd(120, '填')))
                as LedgerOutcome.Written).text
        }
        val note = ReviewLedger.parse(text).first().note
        assertEquals(1, Regex("原判 ").findAll(note).count())
        assertTrue("最后一跳必须在场：$note", note.contains("段5"))
        assertTrue(note.length <= ReviewLedger.NOTE_MAX)
    }
}
