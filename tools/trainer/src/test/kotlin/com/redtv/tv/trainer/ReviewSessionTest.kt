package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.Mod1Scorer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewSessionTest {

    private val model = FilterModel.parse(
        "block_threshold=1.01\npos_count=1\nneg1_count=1\nneg2_count=0\nfeature_count=2\n" +
            FilterModel.WEIGHTS_MARKER + "\n总裁\t0.9\n将军\t0.8\n"
    )

    private inner class Harness(
        rowsIn: List<VideoRow>,
        ledgerText: String = "",
        tableText: String? = ReviewPurgeTable.derive(emptyList()),
        assetLiveIn: Set<String> = emptySet(),
        deviceLiveIn: Set<String> = emptySet(),
        purgeError: String? = null,
        gateGreen: Boolean = true,
        scoringIn: Mod1Scoring = Mod1Scoring(null, model)
    ) {
        var ledger = ledgerText
        var table = tableText
        var ledgerWrites = 0
        var tableWrites = 0
        val purged = ArrayList<String>()
        var assetLiveKeys = assetLiveIn
        var purgeError = purgeError
        var purgeNotInAsset = false
        var purgeTableError: String? = null

        val session = ReviewSession(
            scoring = scoringIn,
            rows = rowsIn,
            evidence = EvidenceIndex(mapOf("真红军长" to setOf("2012")), setOf("真红军长")),
            writers = Writers(
                readLedger = { ledger },
                writeLedger = { ledger = it; ledgerWrites++ },
                readPurgeTable = { table },
                writePurgeTable = {
                    // this. 同理：构造参数同名会遮住属性
                    this.purgeTableError?.let { msg -> throw IllegalStateException(msg) }
                    table = it
                    tableWrites++
                },
                purgeAsset = { entry ->
                    // this. 不能省：同名的构造参数在初始化块里会遮住可变属性，重试测试翻转属性就失效了
                    val err = this.purgeError
                    when {
                        err != null -> PurgeOutcome.Failed(err)
                        this.purgeNotInAsset -> PurgeOutcome.NotInAsset
                        else -> {
                            purged += mergeKey(entry.title, entry.year)
                            assetLiveKeys = assetLiveKeys - mergeKey(entry.title, entry.year)
                            PurgeOutcome.Purged
                        }
                    }
                }
            ),
            assetLiveKeys = { assetLiveKeys },
            deviceLiveKeys = deviceLiveIn,
            deviceKnownKeys = deviceLiveIn,
            reviewGate = { if (gateGreen) ReviewGate.GREEN else ReviewGate.RED },
            now = { "2026-10-26T10:00" }
        )
    }

    private fun video(
        id: String,
        title: String,
        year: String? = "2026",
        description: String = "都市情感网剧，全 24 集。",
        category: String = "爱情",
        live: Boolean = true
    ) = VideoRow(
        id = id, title = title, year = year, category = category, typeName = "",
        sourceName = "极速", description = description, episodeCount = 24, lineCount = 2,
        createTime = Regex("\\d+").find(id)?.value?.toLong() ?: 0L, live = live, fromDevice = true
    )

    private val suspect = video("1", "总裁的替身新娘")
    private val gapOnly = video("2", "血色长桥")
    private val clean = video("3", "真红军长", year = "2012", description = "1935 年红军长征途中，指导员带着伤病员翻雪山。")
    private val three = listOf(suspect, gapOnly, clean)

    @Test
    fun `二跳后能从搜索找回一次且未裁不重复计数`() {
        val h = Harness(listOf(gapOnly))
        val session = h.session
        session.esc()
        assertTrue(session.pullBack(gapOnly.key) is Outcome.Failed)
        session.esc()
        assertNull(session.current())
        assertEquals(1, session.panel().unruled)
        assertFalse(session.panel().retrainReady)
        val hit = session.search("血色").single()
        val out = session.pullBack(hit.key)
        assertTrue(out.toString(), out is Outcome.Advanced)
        assertEquals(gapOnly, session.current()?.row)
        assertTrue(session.pullBack(hit.key) is Outcome.Failed)
        assertEquals(1, session.panel().unruled)
        assertEquals(1, session.panel().queueLeft)
        assertEquals(0, h.ledgerWrites + h.tableWrites + h.purged.size)
        assertTrue(session.actKey("2") is Outcome.NeedConfirm)
        assertTrue(session.esc() is Outcome.Notice)
        assertEquals(0, h.ledgerWrites)
        assertTrue(session.actKey("1") is Outcome.Advanced)
        assertEquals(1, h.ledgerWrites)
        assertTrue(session.panel().clear)
    }

    @Test
    fun `同键墓碑不替换暂存的活行且再次暂存可再次拉回`() {
        val tombstone = gapOnly.copy(id = "9", live = false, description = "旧行")
        val session = Harness(listOf(gapOnly, tombstone)).session
        repeat(2) {
            session.esc()
            session.esc()
            assertNull(session.current())
            session.pullBack(gapOnly.key)
            assertEquals(gapOnly, session.current()?.row)
            assertEquals(1, session.panel().unruled)
        }
    }

    @Test
    fun `已裁卡拉回后不能重复拉回并撤掉待确认判由`() {
        val session = Harness(listOf(suspect)).session
        session.actKey("1")
        assertTrue(session.pullBack(suspect.key) is Outcome.Advanced)
        assertTrue(session.actKey("3") is Outcome.NeedConfirm)
        assertTrue(session.pullBack(suspect.key) is Outcome.Failed)
        assertNotNull(session.pendingConfirmText())
    }

    @Test
    fun `连续拉回时刚选的卡置顶且排在后面的卡仍可处理`() {
        val session = Harness(three).session
        repeat(4) { session.esc() }
        session.pullBack(gapOnly.key)
        session.pullBack(suspect.key)
        assertEquals(listOf(suspect, gapOnly), session.queue().map { it.row })
        assertEquals(2, session.panel().unruled)
        session.actKey("1")
        assertEquals(gapOnly, session.current()?.row)
    }

    @Test
    fun `开局队列按分数排且已裁决的不进来`() {
        val h = Harness(three)
        assertEquals(listOf("1", "2"), h.session.queue().map { it.row.id })
        assertEquals("1", h.session.current()?.row?.id)
        // clean 既有片单命中、又有简介、符合度也没踩过判退线，压根不该出现
        assertFalse(h.session.queue().any { it.row.id == "3" })
    }

    @Test
    fun `留只写台账不清退不写派生表`() {
        val h = Harness(three)
        val out = h.session.actKey("1")
        assertTrue(out is Outcome.Advanced)
        assertTrue(h.ledger.contains("\tkeep\t"))
        assertTrue("留的那条不该进派生表", !h.table!!.contains("总裁的替身新娘"))
        assertEquals("keep 不该碰 asset 库", emptyList<String>(), h.purged)
        assertEquals("派生表要整表重写一次", 1, h.tableWrites)
    }

    @Test
    fun `不留必须先二次确认且确认前一字不写`() {
        val h = Harness(three, assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026")))
        val first = h.session.actKey("2")
        assertTrue("不留要先进确认态：$first", first is Outcome.NeedConfirm)
        assertTrue((first as Outcome.NeedConfirm).text.contains("按 Enter 确认"))
        assertEquals("确认前不许写台账", 0, h.ledgerWrites)
        assertEquals("确认前不许清退", emptyList<String>(), h.purged)
        assertEquals(suspect.key, h.session.current()?.row?.key)
    }

    @Test
    fun `重复清退键和更换判由都只更新选择不会写入或跳卡`() {
        for (second in listOf("2", "3", "4")) {
            val h = Harness(three)
            h.session.actKey("2")
            val out = h.session.actKey(second)
            assertEquals("第二次按 $second 不得写台账", 0, h.ledgerWrites)
            assertTrue(h.purged.isEmpty())
            assertEquals(0, h.tableWrites)
            assertEquals(suspect, h.session.current()?.row)
            assertTrue(out is Outcome.NeedConfirm)
            assertTrue(h.session.esc() is Outcome.Notice)
            assertTrue(h.session.confirm() is Outcome.Failed)
            assertEquals(suspect, h.session.current()?.row)
            assertEquals(0, h.ledgerWrites + h.tableWrites + h.purged.size)
        }
    }

    @Test
    fun `只有 Enter 能按当前判由写一次且不能推进第二张`() {
        for (change in listOf(false, true)) {
            val h = Harness(three)
            h.session.actKey("2")
            if (change) h.session.actKey("3")
            assertTrue(h.session.confirm() is Outcome.Advanced)
            assertTrue(h.session.confirm() is Outcome.Failed)
            assertEquals(if (change) Verdict.RED_REJECT else Verdict.NOTRED, ReviewLedger.parse(h.ledger).single().verdict)
            assertEquals(1, h.ledgerWrites)
            assertEquals(listOf(suspect.key), h.purged)
            assertEquals(1, h.tableWrites)
            assertEquals(gapOnly, h.session.current()?.row)
        }
    }

    @Test
    fun `确认之后三步按台账墓碑派生表的顺序落地`() {
        val h = Harness(three, assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026")))
        h.session.actKey("2")
        assertTrue(h.session.confirm() is Outcome.Advanced)
        assertTrue(h.ledger.contains("\tnotred\t"))
        assertEquals(listOf(mergeKey("总裁的替身新娘", "2026")), h.purged)
        assertTrue(h.table!!.contains("总裁的替身新娘\t2026"))
        assertEquals("2", h.session.current()?.row?.id)
    }

    @Test
    fun `取消确认不写任何东西`() {
        val h = Harness(three)
        h.session.actKey("3")
        assertTrue(h.session.cancel() is Outcome.Notice)
        assertEquals(0, h.ledgerWrites)
        assertEquals(emptyList<String>(), h.purged)
        assertEquals("取消后卡片还停在同一条", suspect.key, h.session.current()?.row?.key)
    }

    @Test
    fun `asset 清退失败时卡片停住并给出错因`() {
        val h = Harness(three, purgeError = "asset 库里命中 2 行，歧义不清退")
        h.session.actKey("2")
        val failed = h.session.confirm()
        assertTrue("清退失败必须变红：$failed", failed is Outcome.Failed)
        assertTrue((failed as Outcome.Failed).text.contains("歧义不清退"))
        assertEquals("失败不许推队列", suspect.key, h.session.current()?.row?.key)
        // 台账写了（顺序在前、重试幂等），派生表没写（不掩盖没做完的欠账）
        assertTrue(h.ledger.contains("\tnotred\t"))
        assertEquals(0, h.tableWrites)
        assertTrue("红条要报欠账", h.session.panel().debt >= 1)
    }

    @Test
    fun `清退失败后修好重试会补做且台账不叠第二行`() {
        val key = mergeKey("总裁的替身新娘", "2026")
        val h = Harness(three, assetLiveIn = setOf(key), purgeError = "asset 歧义不清退")
        h.session.actKey("2")
        assertTrue(h.session.confirm() is Outcome.Failed)
        assertEquals("失败后卡片停在原条", suspect.key, h.session.current()?.row?.key)
        h.purgeError = null
        h.session.actKey("2")
        assertTrue("重试要能补齐后果：${h.session.confirm()}", h.session.current()?.row?.id == "2")
        assertEquals("台账只写过一次", 1, h.ledgerWrites)
        assertEquals(listOf(key), h.purged)
        assertTrue(h.table!!.contains("总裁的替身新娘\t2026"))
    }

    @Test
    fun `跳过只挪队尾且同一轮最多再出现一次`() {
        val h = Harness(three)
        assertTrue(h.session.actKey("Esc") is Outcome.Advanced)
        assertEquals("2", h.session.current()?.row?.id)
        h.session.actKey("Esc")
        assertEquals("跳过两次后回到队首那条", "1", h.session.current()?.row?.id)
        assertTrue(h.session.actKey("Esc") is Outcome.Advanced)
        // 第三跳把 1 号退出本轮，但 1 号与还在队尾的 2 号都仍无裁决
        assertEquals(2, h.session.panel().unruled)
    }

    @Test
    fun `Esc 在确认态里是取消平时是跳过`() {
        val h = Harness(three)
        // 平时：Esc 就是跳过，卡片前进到下一张
        assertTrue(h.session.esc() is Outcome.Advanced)
        assertEquals("2", h.session.current()?.row?.id)
        // 确认态：Esc 只取消，不许顺手把这条也跳掉
        assertTrue(h.session.actKey("2") is Outcome.NeedConfirm)
        val out = h.session.esc()
        assertTrue("确认态里的 Esc 应当是取消：$out", out is Outcome.Notice)
        assertEquals("取消后卡片还停在这条", "2", h.session.current()?.row?.id)
        assertEquals(0, h.ledgerWrites)
        assertEquals(emptyList<String>(), h.purged)
    }

    @Test
    fun `非法按键不写盘`() {
        val h = Harness(three)
        listOf("9", "", "q", "1 ", "Enter").forEach { bad ->
            val out = h.session.actKey(bad)
            assertTrue("$bad 必须被拒：$out", out is Outcome.Failed)
            assertTrue((out as Outcome.Failed).text.contains("不认识"))
        }
        assertEquals(0, h.ledgerWrites)
        assertEquals(0, h.tableWrites)
    }

    @Test
    fun `台账同键两行时拒绝裁决并列出行号`() {
        val dupe = listOf(
            "A\t11\t总裁的替身新娘\t2026\t未比\tnotred\t原判\t2026-10-12T09:00",
            "A\t12\t总裁的替身新娘\t2026\t未比\tkeep\t原判\t2026-10-13T09:00"
        ).joinToString("\n", postfix = "\n")
        val h = Harness(three, ledgerText = dupe)
        // 已经裁过的键不再进队列，所以要用搜索拉回来重裁
        val pulled = h.session.search("总裁")
        assertEquals(1, pulled.size)
        assertTrue(h.session.pullBack(pulled.first().key) is Outcome.Advanced)
        val out = h.session.actKey("1")
        assertTrue("重复行必须拒绝：$out", out is Outcome.Failed)
        assertTrue((out as Outcome.Failed).text.contains("第 1 行"))
        assertTrue(out.text.contains("第 2 行"))
        assertEquals(0, h.ledgerWrites)
    }

    @Test
    fun `改判从搜索拉回卡片显示原判并就地改写`() {
        val ruledText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tscore=0.9312\t2026-10-12T09:00\n"
        val h = Harness(three, ledgerText = ruledText, tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))))
        assertNull(h.session.current()?.takeIf { it.row.id == "1" })
        val hit = h.session.search("总裁").single()
        assertEquals("notred", hit.verdict?.wire)
        assertTrue(h.session.pullBack(hit.key) is Outcome.Advanced)
        assertEquals(suspect.key, h.session.current()?.row?.key)
        assertTrue(h.session.ruledHintOf(suspect.key)!!.contains("已有裁决：notred（2026-10-12）"))
        assertTrue(h.session.actKey("1") is Outcome.Advanced)
        assertFalse("改判是就地改写，不许叠第二行", h.ledger.contains("\nE\t1\t总裁的替身新娘"))
        assertTrue(h.ledger.contains("原判 notred 2026-10-12T09:00 →"))
        assertTrue(h.ledger.contains("\tkeep\t"))
        assertEquals(1, h.ledgerWrites)
    }

    @Test
    fun `改判成留不回滚已清退的条目并在卡片上警示`() {
        val ruledText = "E\t1\t总裁的替身新娘\t2026\t未比\tform-reject\tscore=0.9312\t2026-10-12T09:00\n"
        val h = Harness(three, ledgerText = ruledText, tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))))
        h.session.pullBack(suspect.key)
        val out = h.session.actKey("1")
        assertTrue(out is Outcome.Advanced)
        assertTrue("keep 不回滚清退：${h.session.ruledHintOf(suspect.key)}", h.session.ruledHintOf(suspect.key)!!.contains("不会自动复活"))
        assertEquals("改判成留不许去动 asset 库", emptyList<String>(), h.purged)
    }

    @Test
    fun `改判为留或挂错简介后同判重试只补派生表`() {
        for (action in listOf(Action.KEEP, Action.WRONG_WORK)) {
            val h = Harness(listOf(suspect), assetLiveIn = setOf(suspect.key))
            val session = h.session
            assertTrue(session.actKey("2") is Outcome.NeedConfirm)
            assertTrue(session.confirm() is Outcome.Advanced)
            assertTrue(session.pullBack(suspect.key) is Outcome.Advanced)
            h.purgeTableError = "模拟写入失败"
            assertTrue(session.actKey(action.key) is Outcome.Failed)
            val saved = h.ledger
            assertEquals(action.verdict, ReviewLedger.parse(saved).single().verdict)
            assertTrue("连续失败仍须停在原卡", session.actKey(action.key) is Outcome.Failed)
            assertEquals(suspect.key, session.current()?.row?.key)
            assertEquals(1, session.panel().debt)

            h.purgeTableError = null
            session.actKey(action.key)
            assertEquals("# title\tyear\n", h.table)
            assertTrue(session.panel().clear)
            assertNull(session.current())
            assertEquals(action.verdict, session.batchSnapshot().single().verdict)
            assertTrue(session.pullBack(suspect.key) is Outcome.Advanced)
            assertTrue(session.actKey(action.key) is Outcome.Notice)
            assertEquals(saved, h.ledger)
            assertEquals(2, h.ledgerWrites)
            assertEquals(2, h.tableWrites)
            assertEquals(listOf(suspect.key), h.purged)
        }
    }

    @Test
    fun `重开后同判也能只修派生表并保留其他清退行`() {
        val h = Harness(listOf(suspect),
            ledgerText = "E\t1\t总裁的替身新娘\t2026\t未比\tkeep\tnote\t2026-10-25T09:00\n" +
                "E\t2\t虚构乙\t2026\t未比\tnotred\tnote\t2026-10-25T09:01\n",
            tableText = "# title\tyear\n总裁的替身新娘\t2026\n虚构乙\t2026\n")
        assertEquals(1, h.session.panel().debt)
        assertFalse(h.session.panel().clear)
        assertTrue(h.session.pullBack(suspect.key) is Outcome.Advanced)
        h.session.actKey("1")
        assertEquals("# title\tyear\n虚构乙\t2026\n", h.table)
        assertEquals(1, h.tableWrites)
        assertEquals(0, h.ledgerWrites)
        assertTrue(h.purged.isEmpty())
        assertTrue(h.session.batchSnapshot().isEmpty())
        assertTrue(h.session.panel().clear)
    }

    @Test
    fun `空队列也必须能核对完整台账与派生表才可重训收工`() {
        for (table in listOf(null, "坏行\n", "# 旧表头\n")) {
            val p = Harness(emptyList(), tableText = table).session.panel()
            assertFalse(p.retrainReady)
            assertFalse(p.clear)
        }
        assertFalse(Harness(emptyList(), ledgerText = "坏行\n").session.panel().retrainReady)
    }

    @Test
    fun `派生表整表派生会带走历史负裁决`() {
        val old = "C\t7\t乱世三美人\t1988\t未比\tred-reject\t历史裁决\t2026-10-08T09:00\n"
        val h = Harness(three, ledgerText = old)
        h.session.actKey("2")
        h.session.confirm()
        assertTrue("派生表是整表投影，历史不留也得在里面", h.table!!.contains("乱世三美人\t1988"))
        assertTrue(h.table!!.contains("总裁的替身新娘\t2026"))
    }

    @Test
    fun `盘上派生表被手改时开局给出漂移警告`() {
        val derived = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026")))
        val tampered = derived.replace("总裁的替身新娘", "总裁的替身新娘X")
        val h = Harness(
            three,
            ledgerText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tscore=0.9312\t2026-10-12T09:00\n",
            tableText = tampered,
            assetLiveIn = emptySet(),
            deviceLiveIn = setOf(mergeKey("总裁的替身新娘", "2026"))
        )
        val warnings = h.session.startupWarnings()
        assertTrue("要报出行号：$warnings", warnings.any { it.contains("第 2 行") })
        assertEquals(ReviewPurgeTable.derive(ReviewLedger.negativesOf(ReviewLedger.parse(h.ledger))), h.session.rebuildTableText())
    }

    @Test
    fun `四态对账分开数欠账与待装机`() {
        val key = mergeKey("总裁的替身新娘", "2026")
        val h = Harness(
            three,
            ledgerText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n",
            tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))),
            assetLiveIn = setOf(key),
            deviceLiveIn = setOf(key)
        )
        val p = h.session.panel()
        assertEquals(1, p.debt)
        assertEquals(0, p.pendingInstall)
        assertFalse(p.clear)
        // asset 已清、设备还活 = 待装机，不是欠账
        val h2 = Harness(
            three,
            ledgerText = h.ledger,
            tableText = h.table,
            assetLiveIn = emptySet(),
            deviceLiveIn = setOf(key)
        )
        assertEquals(0, h2.session.panel().debt)
        assertEquals(1, h2.session.panel().pendingInstall)
    }

    @Test
    fun `清零要四件同时为真`() {
        val key = mergeKey("总裁的替身新娘", "2026")
        val bridge = mergeKey("血色长桥", "2026")
        val ruled = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n" +
            "E\t2\t血色长桥\t2026\t未比\tnotred\tnote\t2026-10-25T09:01\n"
        val table = ReviewPurgeTable.derive(
            listOf(TitleYearPair("血色长桥", "2026"), TitleYearPair("总裁的替身新娘", "2026"))
        )
        // 两条负裁决都还活在设备上：待装机 2，不阻止清零，但必须常驻显示
        val onDevice = setOf(key, bridge)
        val h = Harness(three, ledgerText = ruled, tableText = table, assetLiveIn = emptySet(), deviceLiveIn = onDevice, gateGreen = false)
        val p = h.session.panel()
        assertEquals(0, p.suspects)
        assertEquals(0, p.unruled)
        assertEquals(0, p.debt)
        assertEquals(2, p.pendingInstall)
        assertFalse("回测没绿就不能报清零", p.clear)
        val green = Harness(three, ledgerText = ruled, tableText = table, assetLiveIn = emptySet(), deviceLiveIn = onDevice, gateGreen = true)
        assertTrue(green.session.panel().clear)
        assertEquals("待装机常驻显示", 2, green.session.panel().pendingInstall)
    }

    @Test
    fun `卡片文案自证分数理由证据与来源`() {
        val h = Harness(three)
        val c = h.session.current()!!
        val note = h.session.noteOf(c)
        assertTrue(note, note.contains("score=0.2891"))
        assertTrue(note, note.contains("reason=总裁"))
        assertTrue(note, note.contains("片单未命中/简介缺失"))
        assertTrue(note, note.contains("设备库"))
        assertTrue(note, note.contains("来源=极速"))
        assertTrue(note, note.contains("分类=爱情"))
        // I-2：note 会跟着裁决一起落进台账，那行 `score=` 同样必须自带方向口径
        assertTrue("note 里的读数要带方向标注：$note", note.contains("符合度：越低越该退"))
    }

    @Test
    fun `仅 asset 存在的条目 id 带 asset 前缀`() {
        val assetOnly = video("asset:900", "总裁只在预置库", category = "爱情")
        val h = Harness(listOf(assetOnly))
        val c = h.session.current()!!
        assertEquals("asset:900", c.row.id)
        h.session.actKey("1")
        assertTrue(h.ledger.contains("E\t900\t总裁只在预置库"))
    }

    @Test
    fun `搜索只做题名包含匹配且最多二十条`() {
        val many = (1..30).map { video("${it + 100}", "总裁第${it}季") }
        val h = Harness(many + three)
        assertEquals(20, h.session.search("总裁第").size)
        assertTrue(h.session.search("  ").isEmpty())
        assertTrue(h.session.search("查无此片").isEmpty())
        assertEquals(1, h.session.search("长桥").size)
    }

    @Test
    fun `队列清空后 actKey 报队列空而不是崩`() {
        val h = Harness(listOf(suspect))
        assertTrue(h.session.actKey("1") is Outcome.Advanced)
        assertNull(h.session.current())
        val out = h.session.actKey("1")
        assertTrue("空队列不许当成就裁完了：$out", out is Outcome.Failed)
        assertTrue((out as Outcome.Failed).text.contains("队列已空"))
    }

    @Test
    fun `墓碑行不进队列但仍参与对账`() {
        val dead = video("9", "总裁的替身新娘", live = false)
        val h = Harness(listOf(dead, gapOnly))
        assertTrue("墓碑不进队列", h.session.queue().none { it.row.id == "9" })
        assertNotNull(h.session.search("总裁").singleOrNull())
    }

    @Test
    fun `重训前置不收最近一次回测绿`() {
        val key = mergeKey("总裁的替身新娘", "2026")
        val ruled = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n" +
            "E\t2\t血色长桥\t2026\t未比\tnotred\tnote\t2026-10-25T09:01\n"
        val table = ReviewPurgeTable.derive(
            listOf(TitleYearPair("血色长桥", "2026"), TitleYearPair("总裁的替身新娘", "2026"))
        )
        val h = Harness(
            three, ledgerText = ruled, tableText = table,
            assetLiveIn = emptySet(), deviceLiveIn = setOf(key), gateGreen = false
        )
        val p = h.session.panel()
        assertEquals(0, p.debt)
        assertFalse("回测红的时候不能收工", p.clear)
        assertTrue("但必须能重训，否则第一次永远点不动", p.retrainReady)
    }

    @Test
    fun `还有未裁卡片或欠账就不能重训`() {
        assertFalse(Harness(three).session.panel().retrainReady)
        val key = mergeKey("总裁的替身新娘", "2026")
        val h = Harness(
            emptyList(),
            ledgerText = "E\t1\t总裁的替身新娘\t2026\t未比\tnotred\tnote\t2026-10-25T09:00\n",
            tableText = ReviewPurgeTable.derive(listOf(TitleYearPair("总裁的替身新娘", "2026"))),
            assetLiveIn = setOf(key),
            deviceLiveIn = setOf(key)
        )
        assertEquals(1, h.session.panel().debt)
        assertFalse(h.session.panel().retrainReady)
    }

    @Test
    fun `只有回测不绿时也不能收工`() {
        // 队列 0、欠账 0，但最近一次回测不绿：clear 是四条与门，少一条就不算收工
        val h = Harness(emptyList(), gateGreen = false)
        val p = h.session.panel()
        assertEquals(0, p.suspects)
        assertEquals(0, p.debt)
        assertEquals(0, p.queueLeft)
        assertFalse("clear 必须是四条与门，回测绿也算一条", p.clear)
    }

    // ---- Task 7：会话侧接简介（分数、通道标识、落批的裁决行）--------------------

    /** 双通道小权重表：`t:总裁` 只有题名路命中，`d:乡下` 只有简介路命中 */
    private val dualModel = FilterModel(
        weights = mapOf("t:总裁" to 5.0, "d:乡下" to 6.0),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )

    /** 32 个有效字，够 `FilterFeatures.DESC_MIN_CHARS`（30）才会被路由到简介通道 */
    private val longSynopsis = "乡下出生的少年十岁进城打工，二十年后再回故乡，母亲那间面馆已经关了门。"

    @Test
    fun `候选把简介一起交给模型并标出证据来自简介`() {
        val h = Harness(
            listOf(video("1", "总裁的替身新娘", description = longSynopsis)),
            scoringIn = Mod1Scoring(null, dualModel)
        )
        val c = h.session.current()!!
        assertEquals(FilterChannel.SYNOPSIS, c.channel)
        assertEquals("乡下", c.reason)
        // 符合度口径：fit = 1 − 兜底通道的非红置信度，sigmoid(6.0)=0.9975 → 0.0025
        assertTrue("卡片那行要带通道标识：${h.session.noteOf(c)}",
            h.session.noteOf(c).contains("score=0.0025（简介）"))
    }

    @Test
    fun `短简介走题名兜底并标出题名`() {
        val h = Harness(listOf(video("1", "总裁的替身新娘")), scoringIn = Mod1Scoring(null, dualModel))
        val c = h.session.current()!!
        assertEquals(FilterChannel.TITLE, c.channel)
        // fit = 1 − sigmoid(5.0) = 1 − 0.9933
        assertTrue("卡片那行要带通道标识：${h.session.noteOf(c)}",
            h.session.noteOf(c).contains("score=0.0067（题名）"))
    }

    @Test
    fun `旧模型没有简介通道时通道与判由照走题名`() {
        // 随包这份之前的旧模型（无前缀键 → parse 后只有 t: 权重）：喂了简介也照样走题名。
        // 分数不再与旧口径逐位相同——B12 起卡片那行是符合度 1 − 0.7109 = 0.2891，方向翻了过去。
        val h = Harness(listOf(video("1", "总裁的替身新娘", description = longSynopsis)), scoringIn = Mod1Scoring(null, model))
        val c = h.session.current()!!
        assertEquals(FilterChannel.TITLE, c.channel)
        assertEquals("总裁", c.reason)
        assertTrue(h.session.noteOf(c).contains("score=0.2891（题名）"))
    }

    @Test
    fun `落批的裁决行要带上这条的简介`() {
        val h = Harness(
            listOf(video("1", "总裁的替身新娘", description = longSynopsis)),
            scoringIn = Mod1Scoring(null, dualModel),
            assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026"))
        )
        h.session.actKey("2")
        assertTrue(h.session.confirm() is Outcome.Advanced)
        val b = h.session.batchSnapshot().single()
        assertEquals(longSynopsis, b.synopsis)
    }

    @Test
    fun `预置库查无此条时如实告知且队列照走`() {
        val h = Harness(three)                 // assetLiveIn 为空：预置库里本就没有这一条
        h.purgeNotInAsset = true
        assertTrue("仍要先二次确认", h.session.actKey("2") is Outcome.NeedConfirm)
        val out = h.session.confirm()
        assertTrue("查无此条不是失败，队列必须照走：$out", out is Outcome.Advanced)
        assertEquals("2", h.session.current()?.row?.id)
        assertTrue("台账照写", h.ledger.contains("\tnotred\t"))
        assertTrue("派生表照写（设备指令不能少）", h.table!!.contains("总裁的替身新娘\t2026"))
        assertEquals("asset 一个字节都不该被写成墓碑", emptyList<String>(), h.purged)
        val warn = (out as Outcome.Advanced).warn
        assertTrue("要给出实话：$warn", warn != null && warn.contains("预置片库里没有可清退的活行"))
        assertEquals("本就不存在不算欠账（spec §9.4）", 0, h.session.panel().debt)
    }

    @Test
    fun `真清退成功时不许冒出查无此条的话`() {
        val h = Harness(three, assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026")))
        h.session.actKey("2")
        val out = h.session.confirm() as Outcome.Advanced
        assertNull("成功清退不该带警告：${out.warn}", out.warn)
        assertEquals(listOf(mergeKey("总裁的替身新娘", "2026")), h.purged)
    }

    @Test
    fun `待确认态要能被会话自报而不只靠本次按键结果`() {
        val h = Harness(three)
        assertNull("平时没有待确认", h.session.pendingConfirmText())
        val first = h.session.actKey("2") as Outcome.NeedConfirm
        val replay = h.session.pendingConfirmText()
        assertNotNull("刷新要还能看见横幅", replay)
        assertEquals("重放的文案必须与按键结果逐字相同", first.text, replay)
        h.session.cancel()
        assertNull("取消后不许再重放", h.session.pendingConfirmText())
    }

    @Test
    fun `清退成功但派生表失败后重试，不许再说本就没有这一条`() {
        val h = Harness(three, assetLiveIn = setOf(mergeKey("总裁的替身新娘", "2026")))
        h.session.actKey("2")
        h.purgeTableError = "磁盘满"
        val first = h.session.confirm()
        assertTrue("派生表失败要停住：$first", first is Outcome.Failed)
        assertEquals("asset 这一轮真的清退过", listOf(mergeKey("总裁的替身新娘", "2026")), h.purged)

        // 真实 AssetTombstone 第二次会把已墓碑化的条目回成 NotLive：这里用开关模拟同一事实
        h.purgeTableError = null
        h.purgeNotInAsset = true
        assertTrue("重按清退键仍要二次确认", h.session.actKey("2") is Outcome.NeedConfirm)
        val warn = (h.session.confirm() as Outcome.Advanced).warn
        assertTrue("重试路径仍要有一句实话：$warn", warn != null)
        assertFalse("上一轮已经打过墓碑，不能说成没打：$warn", warn!!.contains("没打墓碑"))
        assertFalse("也不能再说成片库里本就没有：$warn", warn.contains("本就没有"))
        assertTrue("要说清是两种可能之一：$warn", warn.contains("或上一轮已经清退过"))
    }

    // ---- B12-fix1 / S-1：一次全库前向按行内容记忆化 --------------------------------

    /** 三条各不相同、且都过 `FilterFeatures.DESC_MIN_CHARS`（30 有效字）的简介，保证每行都真走模型通道 */
    private val synopsisB = "雪山上的伤病员被指导员一路抬着走，埋进异乡的土里，谁也没能回到出发的那个村。"
    private val synopsisC = "码头工人罢工的第三天，工头带着巡捕挨家砸门，仓库里的米袋子还是没有人动过。"
    private val synopsisD = "少年在戏班子里练了十年，出师那天把师父送的那把刀埋进了后院的老槐树下面。"

    /**
     * S-1 的牙：改之前每一次 `candidates()` 都重打一遍全库前向（真机读数 ≈19 s/程，
     * 一个按键要 3–5 程），这个计数就是那笔账本身。
     *
     * 夹具刻意让三个数互不相等——**行数 5、折叠键 3、去重后的 (题名,简介) 对 4**：
     * - 不缓存 ⇒ 5 次；
     * - 拿 `row.key` 当缓存键 ⇒ 3 次（一行会读到另一行简介打出来的分，那是行为改变不是提速）；
     * - 按 judge 的真实输入对 `title to description` 记忆化 ⇒ 4 次，正是这条断言要的数。
     * 所以它同时钉住「记忆化的键是内容、不是行键」与「同内容的两行不重复打」。
     */
    @Test
    fun `全库前向按题名与简介记忆化，后续按键不再重打`() {
        val forwards = IntArray(1)
        // 假打分器只负责数前向：返回 0.5（模型通道、不踩判退线），入队靠的是证据缺口
        val counting = Mod1Scoring(Mod1Scorer { _ -> forwards[0]++; 0.5 }, model)
        val ruledKey = mergeKey("甲片", "2003")
        val rows = listOf(
            video("1", "甲片", year = "2001", description = longSynopsis),
            video("2", "甲片", year = "2001", description = synopsisB, live = false),  // 同键异简介
            video("3", "甲片", year = "2003", description = longSynopsis),             // 异键同简介
            video("4", "乙片", year = "2010", description = synopsisC),
            video("5", "乙片", year = "2010", description = synopsisD, live = false)   // 同键异简介
        )
        val h = Harness(
            rows,
            ledgerText = "E\t3\t甲片\t2003\t未比\tnotred\tnote\t2026-10-25T09:00\n",
            scoringIn = counting
        )
        val pairs = rows.map { it.title to it.description }.distinct().size
        val keys = rows.map { it.key }.distinct().size
        // 夹具自己先交代：三个数必须分开，否则这条钉不出「按内容记忆化」
        assertTrue("夹具要能区分 行数/键数/内容对数：rows=${rows.size} keys=$keys pairs=$pairs",
            keys < pairs && pairs < rows.size)

        h.session.queue()
        assertEquals("首次全库打分要恰好打「去重后的 (题名,简介) 对」那么多遍", pairs, forwards[0])

        val baseline = forwards[0]
        val hit = h.session.search("甲片").first { it.key == ruledKey }
        assertTrue("已裁决的那条要能拉回（`queue()` 的 pinned 路径原来在这里打了两遍全库）：$hit",
            h.session.pullBack(hit.key) is Outcome.Advanced)
        repeat(3) {
            assertNotNull("卡片必须还在", h.session.current())
            h.session.panel()
            h.session.queue()
            h.session.search("乙片")
        }
        assertEquals(
            "后续按键（pullBack/current/panel/queue/search）一次前向都不许多打：基线 $baseline，现在 ${forwards[0]}",
            baseline, forwards[0]
        )
    }
}
