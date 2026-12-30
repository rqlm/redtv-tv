package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 重训链路的读数、门槛与回退判据（spec §11 / §13.1 #5）。
 *
 * 全部按「报告与 stdout 是两条独立来源」来验：任何一处读不出正确数字，宁可当场抛，
 * 也不许给默认值——这张表是要拿去判断模型有没有变好的。
 */
class RetrainTest {

    private val goodStdout = """
        textbook=含层② pos=871 neg=210 features=1500
        model=app/src/main/assets/filter_model.txt bytes=46011 md5=9c2b178b06425d4f10a924eb8eeae58e
        corpus=core/spider/src/test/resources/mod1_corpus.tsv
        keep-veto keeps=29 purgeHits=0
        report=docs/superpowers/specs/evidence/2026-10-13-mod1/backtest.md
    """.trimIndent()

    /** 与盘上真报告的列式一一对齐的最小样张（表头文字也照抄，改动表格要在这里先红） */
    private val report = """
        # MOD-1 回测报告

        ## 1. 教材规模

        | 侧 | 层 | 条数（折叠后）| 折进来的原始裁决行 |
        |---|---|---|---|
        | 正 | 预置库活条目 | 871 | 879 |
        | 负 | ① 内容非红 | 178 | 186 |
        | 负 | ② 红而用户不收 | 32 | 34 |

        ## 4. 留出集表现（模型没见过留出条目）

        | 阈值 | 误杀留出正样本 | 拦下留出负样本 |
        |---|---|---|
        | 0.50 | 174 | 41/41 |
        | 0.90 | 19 | 14/41 |
        | 1.00 | 0 | 0/41 |

        ## 5. 权重最高的 20 个片段
    """.trimIndent()

    @Test
    fun `stdout 五项读数缺一不可`() {
        val r = Retrain.parseTrainStdout(goodStdout)
        assertEquals(871, r.pos)
        assertEquals(210, r.neg)
        assertEquals(1500, r.features)
        assertEquals(46011, r.bytes)
        assertEquals("9c2b178b06425d4f10a924eb8eeae58e", r.md5)
    }

    @Test
    fun `stdout 少 features 就停住并且点名是哪个字段`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.parseTrainStdout("textbook=含层② pos=871 neg=210\nmodel= x bytes=1 md5=00000000000000000000000000000000\n")
        }
        assertTrue("报错要点名缺的字段：${e.message}", e.message!!.contains("features"))
    }

    @Test
    fun `md5 只认 32 位小写十六进制`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.parseTrainStdout(
                "textbook=含层② pos=1 neg=1 features=1\nmodel=m bytes=1 md5=XYZ\n"
            )
        }
        assertTrue(e.message!!.contains("md5"))
    }

    @Test
    fun `教材三档从报告 §1 取，stdout 只给合计`() {
        val t = Retrain.textbookCounts(report)
        assertEquals(871, t.pos)
        assertEquals(178, t.neg1)
        assertEquals(32, t.neg2)
        // stdout 的 neg 是层①+层②：这条等式是两份来源唯一的交叉点
        assertEquals(Retrain.parseTrainStdout(goodStdout).neg, t.neg1 + t.neg2)
    }

    @Test
    fun `报告 §1 少了层② 那行要停住`() {
        val cut = report.replace("| 负 | ② 红而用户不收 | 32 | 34 |\n", "")
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.textbookCounts(cut) }
        assertTrue("报错要指名是哪一档读不出：${e.message}", e.message!!.contains("②"))
    }

    @Test
    fun `留出集按阈值取数，最高阈值那行误杀为 0`() {
        val rows = Retrain.holdoutRows(report)
        assertEquals(3, rows.size)
        assertEquals(19, Retrain.killAt(rows, "0.90"))
        assertEquals(0, Retrain.killAt(rows, "1.00"))
        assertEquals("14/41", rows.first { it.threshold == "0.90" }.caught)
    }

    @Test
    fun `没有放行线那一行时报错而不是回 0`() {
        val cut = report.replace("| 0.90 | 19 | 14/41 |\n", "")
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.killAt(Retrain.holdoutRows(cut), "0.90") }
        assertTrue(e.message!!.contains("0.90"))
    }

    @Test
    fun `§4 小节整段不见也要停住`() {
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.holdoutRows("## 1. 教材规模\n") }
        assertTrue(e.message!!.contains("§4"))
    }

    @Test
    fun `§4 列序变了不许按第 2 格硬取`() {
        val shuffled = report.replace("| 0.90 | 19 | 14/41 |", "| 0.90 | 14/41 | 19 |")
        val e = assertThrows(IllegalArgumentException::class.java) { Retrain.holdoutRows(shuffled) }
        assertTrue(e.message!!.contains("第 2 格"))
    }

    @Test
    fun `留出集只认 §4，前面的三格阈值表不算`() {
        val withEarlier = """
            ## 2. 开拦阈值
            | 阈值 | 拦下 | 漏放 |
            |---|---|---|
            | 0.90 | 999 | 777 |

            ## 4. 留出集表现（模型没见过留出条目）
            | 阈值 | 误杀留出正样本 | 拦下留出负样本 |
            |---|---|---|
            | 0.90 | 19 | 14/41 |

            ## 5. 权重最高的 20 个片段
        """.trimIndent()
        val rows = Retrain.holdoutRows(withEarlier)
        assertEquals(1, rows.size)
        assertEquals(19, rows.single().killPos)
    }

    @Test
    fun `留出集里误杀为 0 的最高阈值取满分线`() {
        assertEquals(1.0, Retrain.bestSafeLine(Retrain.holdoutRows(report))!!, 1e-9)
        val noSafe = report.replace("| 1.00 | 0 |", "| 1.00 | 1 |")
        assertNull(Retrain.bestSafeLine(Retrain.holdoutRows(noSafe)))
    }

    @Test
    fun `stdout 与报告对不上时点名是哪一项`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.crossCheck(Retrain.Readout(880, 210, 1500, 46011, "0".repeat(32)), Retrain.textbookCounts(report))
        }
        assertTrue("报错要点名 pos：${e.message}", e.message!!.startsWith("pos"))
        val e2 = assertThrows(IllegalArgumentException::class.java) {
            Retrain.crossCheck(Retrain.Readout(871, 211, 1500, 46011, "0".repeat(32)), Retrain.textbookCounts(report))
        }
        assertTrue("报错要点名 neg：${e2.message}", e2.message!!.startsWith("neg"))
    }

    @Test
    fun `上一版差异原样摘录不重算`() {
        val md = report + "\n\n## 7. 模型文件\n\n- 与上一版差异：旧 md5 `abc`，新增 3 片，移除 1 片，阈值 1.01 → 1.01\n"
        assertEquals(
            "- 与上一版差异：旧 md5 `abc`，新增 3 片，移除 1 片，阈值 1.01 → 1.01",
            Retrain.previousDiff(md)
        )
        assertNull(Retrain.previousDiff(report))
    }

    @Test
    fun `历史行是 spec §11 的 12 列且顺序逐字对齐`() {
        assertEquals(
            listOf(
                "time", "model_md5", "model_bytes", "features", "pos", "neg1", "neg2",
                "batch_rejects", "unabsorbed", "holdout_killpos_at_090",
                "suspects_at_090", "control_hit_at_090"
            ),
            Retrain.COLUMNS
        )
        val row = Retrain.historyRow(
            stamp = "2026-10-26T21:30", md5 = "9c2b178b06425d4f10a924eb8eeae58e", bytes = 46011, features = 1500,
            textbook = Retrain.Textbook(865, 182, 34), batchRejects = 6, unabsorbed = 0,
            killPos = 19, suspects = 44, controlHit = 194
        )
        val cells = row.split("\t")
        assertEquals(12, cells.size)
        assertEquals(Retrain.COLUMNS.joinToString("\t"), Retrain.HEADER)
        assertEquals("2026-10-26T21:30", cells[0])
        assertEquals("9c2b178b06425d4f10a924eb8eeae58e", cells[1])
        assertEquals("865", cells[4])
        assertEquals("6", cells[7])
        assertEquals("0", cells[8])
        assertEquals("19", cells[9])
        assertEquals("44", cells[10])
        assertEquals("194", cells[11])
    }

    @Test
    fun `历史行里不许有制表符和换行`() {
        assertThrows(IllegalArgumentException::class.java) {
            Retrain.historyRow(
                stamp = "2026-10-26T21:30", md5 = "a\nb", bytes = 1, features = 1,
                textbook = Retrain.Textbook(1, 1, 1), batchRejects = 0, unabsorbed = 0,
                killPos = 0, suspects = 0, controlHit = 0
            )
        }
    }

    @Test
    fun `盘上还没有历史时补表头`() {
        val out = Retrain.appendHistory(null, "row1")
        assertEquals(Retrain.HEADER + "\nrow1\n", out)
    }

    @Test
    fun `已有表头时只追加，旧行一个字节都不动`() {
        val first = Retrain.appendHistory(null, "row1")
        val second = Retrain.appendHistory(first, "row2")
        assertTrue("追加不能重写已有内容：$second", second.startsWith(first))
        assertEquals(Retrain.HEADER + "\nrow1\nrow2\n", second)
    }

    @Test
    fun `表头对不上就拒绝追加`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Retrain.appendHistory("time\tmodel_md5\nx\ty\n", "row")
        }
        assertTrue(e.message!!.contains("表头"))
    }

    @Test
    fun `末行 md5 必须等于盘上模型，未吸收必须为 0`() {
        val m = "9c2b178b06425d4f10a924eb8eeae58e"
        val green = Retrain.appendHistory(
            null, Retrain.historyRow("2026-10-26T21:30", m, 46011, 1500, Retrain.Textbook(865, 182, 34), 6, 0, 19, 44, 194)
        )
        assertTrue(Retrain.gateGreen(green, m))
        assertFalse(Retrain.gateGreen(green, "0".repeat(32)))
        val red = Retrain.appendHistory(
            green, Retrain.historyRow("2026-10-26T22:00", "a".repeat(32), 46011, 1500, Retrain.Textbook(865, 182, 34), 6, 2, 19, 44, 194)
        )
        assertFalse(Retrain.gateGreen(red, "a".repeat(32)))
        assertFalse(Retrain.gateGreen("", m))
        assertFalse(Retrain.gateGreen(Retrain.HEADER + "\n", m))
        assertFalse(Retrain.gateGreen(Retrain.HEADER + "\n只有三列\n", m))
    }

    @Test
    fun `回退只看磁盘有没有被改写`() {
        assertTrue(Retrain.needsRollback(diskWritten = true, gatePassed = false))
        assertFalse(Retrain.needsRollback(diskWritten = true, gatePassed = true))
        assertFalse(Retrain.needsRollback(diskWritten = false, gatePassed = false))
        assertFalse(Retrain.needsRollback(diskWritten = false, gatePassed = true))
    }

    @Test
    fun `命令两平台都带 offline no-daemon plain 与独立缓存目录`() {
        val win = Retrain.command(isWindows = true, cacheDir = "C:/tmp/review-cache", tasks = Retrain.TRAIN_TASKS)
        assertEquals(listOf("cmd.exe", "/c", "gradlew.bat"), win.subList(0, 3))
        val nix = Retrain.command(isWindows = false, cacheDir = "/tmp/review-cache", tasks = Retrain.GATE_TASKS)
        assertEquals(listOf("./gradlew"), nix.subList(0, 1))
        for (c in listOf(win to "C:/tmp/review-cache", nix to "/tmp/review-cache")) {
            val (list, cache) = c
            assertTrue("必须离线跑：$list", list.contains("--offline"))
            assertTrue("必须 no-daemon，否则超时杀不掉真正的构建：$list", list.contains("--no-daemon"))
            assertTrue("日志要纯文本，红条才能贴给人看：$list", list.contains("--console=plain"))
            assertEquals(cache, list[list.indexOf("--project-cache-dir") + 1])
        }
        assertEquals(":tools:trainer:train", win.last())
        assertEquals(":app:testReleaseUnitTest", nix.last())
    }

    @Test
    fun `门禁跑全量单测不许再用类级过滤`() {
        // 类级过滤让「门禁绿」只描述两个类共 20 条用例，视野外的红一概看不见（smoke §7.2 B）
        assertEquals(listOf(":app:testReleaseUnitTest"), Retrain.GATE_TASKS)
        assertFalse("门禁参数里不许出现 --tests：$Retrain.GATE_TASKS", Retrain.GATE_TASKS.contains("--tests"))
    }

    @Test
    fun `时间戳里的冒号不能带进目录名`() {
        assertEquals("2026-10-26T21-30", Retrain.stampToDir("2026-10-26T21:30"))
    }

    @Test
    fun `日志尾部取末 20 行且保持原顺序`() {
        val text = (1..40).joinToString("\n")
        val tail = Retrain.logTail(text, lines = 20)
        assertEquals(20, tail.lines().size)
        assertEquals("21", tail.lines().first())
        assertEquals("40", tail.lines().last())
        assertEquals("", Retrain.logTail("", lines = 20))
    }

    /** 打分对照：同一份快照、两个模型（spec §11.5 第 4 块） */
    @Test
    fun `因本轮清退出队的不算模型功劳`() {
        val before = FilterModel(mapOf("t:总裁" to 9.0), FilterModel.DISABLED_THRESHOLD)
        val after = FilterModel(emptyMap(), FilterModel.DISABLED_THRESHOLD)
        val rows = listOf(row("总裁爱上我"), row("霸道总裁"), row("志愿军"), row("征途", live = false))
        val d = Retrain.compare(before, after, rows, setOf(mergeKey("霸道总裁", "2020")))
        assertEquals(2, d.suspectsOld)
        assertEquals(0, d.suspectsNew)
        assertEquals(emptyList<String>(), d.entered)
        assertEquals(listOf(mergeKey("总裁爱上我", "2020")), d.leftByModel)
        assertEquals(listOf(mergeKey("霸道总裁", "2020")), d.leftByVerdict)
        assertEquals(0, d.controlOld)
    }

    @Test
    fun `存疑与墓碑对照按活死分侧计数`() {
        val m = FilterModel(mapOf("t:总裁" to 9.0), FilterModel.DISABLED_THRESHOLD)
        val rows = listOf(row("总裁爱上我"), row("志愿军"), row("旧总裁", live = false))
        assertEquals(1, Retrain.suspectsAt(m, rows, Retrain.LINE_090))
        assertEquals(1, Retrain.controlHitAt(m, rows, Retrain.LINE_090))
    }

    /**
     * Task 7：这三处打分点（`suspectsAt` / `controlHitAt` / `compare`）必须和报告侧同一口径接简介。
     * 夹具刻意让题名一个字都打不中、只有简介命中：只喂题名时两侧计数都会掉回 0。
     */
    @Test
    fun `存疑与墓碑对照都要把简介一起交给模型`() {
        val rows = listOf(
            row("甲乙丙丁戊", description = longSynopsis),
            row("戊丁丙乙甲", live = false, description = longSynopsis),
            row("空简介的那部", description = "")
        )
        assertEquals(1, Retrain.suspectsAt(synopsisModel, rows, Retrain.LINE_090))
        assertEquals(1, Retrain.controlHitAt(synopsisModel, rows, Retrain.LINE_090))
    }

    @Test
    fun `compare 的两侧模型都按简介打分`() {
        val rows = listOf(
            row("甲乙丙丁戊", description = longSynopsis),
            row("戊丁丙乙甲", live = false, description = longSynopsis)
        )
        val d = Retrain.compare(synopsisModel, synopsisModel, rows, emptySet())
        assertEquals(1, d.suspectsOld)
        assertEquals(1, d.suspectsNew)
        assertEquals(emptyList<String>(), d.entered)
        assertEquals(emptyList<String>(), d.leftByModel)
        assertEquals(1, d.controlOld)
        assertEquals(1, d.controlNew)
    }

    @Test
    fun `盘上真实报告的表结构还能读`() {
        val f = File(PATH_REPORT)
        assertTrue("回测报告不在盘上：$PATH_REPORT", f.isFile)
        val md = f.readText(Charsets.UTF_8)
        val t = Retrain.textbookCounts(md)
        val rows = Retrain.holdoutRows(md)
        assertTrue(t.pos > 0 && t.neg1 > 0)
        // 阈值越高误杀只会更少：这条单调性坏了说明表格列序变了
        assertTrue(Retrain.killAt(rows, "0.90") >= Retrain.killAt(rows, "1.00"))
    }

    private fun row(title: String, live: Boolean = true, description: String = "") = VideoRow(
        id = "asset:1",
        title = title,
        year = "2020",
        category = "",
        typeName = "",
        sourceName = "",
        description = description,
        episodeCount = 1,
        lineCount = 1,
        createTime = 1L,
        live = live,
        fromDevice = false
    )

    /** 只有 `d:` 一片权重的双通道模型：不喂简介就一片打不中（恒 0.5），喂了够长的简介必然越过 0.90 */
    private val synopsisModel = FilterModel(mapOf("d:乡下" to 9.0), FilterModel.DISABLED_THRESHOLD)

    /** 32 个有效字，过 `FilterFeatures.DESC_MIN_CHARS`（30）这道路由闸 */
    private val longSynopsis = "乡下出生的少年十岁进城打工，二十年后再回故乡，母亲那间面馆已经关了门。"

    // ---- 流程：gradle 是假的，文件系统与判定是真的 ------------------------------

    private val tempDirs = mutableListOf<File>()

    private fun tempDir(tag: String): File =
        File(System.getProperty("java.io.tmpdir"), "redtv-retrain-$tag-${System.nanoTime()}").apply {
            assertTrue("建不起临时目录：$path", mkdirs())
            tempDirs += this
        }

    @After
    fun cleanUp() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }

    private fun writeAt(root: File, rel: String, text: String): File =
        File(root, rel).apply {
            parentFile.mkdirs()
            writeText(text, Charsets.UTF_8)
        }

    /** 仓库根的替身：三件工件齐全，训练前内容是可辨认的字面量，回退后能逐一比对 */
    private fun repoRoot(): File {
        val root = tempDir("root")
        writeAt(root, PATH_MODEL, "OLD-MODEL")
        writeAt(root, ReviewLedger.PATH, "E\t1\t虚构条目\t2020\t未比\tkeep\tnote\t2026-12-01\n")
        writeAt(root, TrainingCorpus.PATH_OUT, "OLD-CORPUS")
        writeAt(root, PATH_REPORT, report)
        return root
    }

    /** 训练后的报告样张：正样本因本轮清退少了 6 条，层① 多 4 条、层② 多 2 条（合计 +6，与 stdout 的 neg 对得上） */
    private val reportAfter = report
        .replace("| 正 | 预置库活条目 | 871 | 879 |", "| 正 | 预置库活条目 | 865 | 873 |")
        .replace("| 负 | ① 内容非红 | 178 | 186 |", "| 负 | ① 内容非红 | 182 | 190 |")
        .replace("| 负 | ② 红而用户不收 | 32 | 34 |", "| 负 | ② 红而用户不收 | 34 | 36 |") +
        "\n\n## 7. 模型文件\n\n- md5：**${md5("NEW-MODEL".toByteArray())}**\n" +
        "- 与上一版差异：旧 md5 `x`，新增 4 片，移除 1 片，阈值 1.01 → 1.01\n"

    private val newModelBytes = "NEW-MODEL".toByteArray(Charsets.UTF_8)

    /**
     * 假的 gradle 调用。`train` 那条按开关改写三件工件，并在 stdout 里报出**真算出来的** md5——
     * 「stdout 读数 == 盘上文件」这条交叉校验在单测里也必须是真的，否则它就只是摆设。
     *
     * inner：要读外层夹具（reportAfter / newModelBytes）与 writeAt，普通嵌套类做不到。
     */
    private inner class FakeGradle(
        private val root: File,
        val writesArtifacts: Boolean = true,
        val trainExit: Int = 0,
        val gateExit: Int = 0
    ) {
        var trainCalls = 0
        var gateCalls = 0

        fun run(cmd: List<String>, logFile: File): Run {
            val train = cmd.contains(Retrain.TRAIN_TASKS.single())
            if (train) trainCalls++ else gateCalls++
            if (train && writesArtifacts && trainExit == 0) {
                writeAt(root, PATH_MODEL, String(newModelBytes, Charsets.UTF_8))
                writeAt(root, TrainingCorpus.PATH_OUT, "NEW-CORPUS")
                writeAt(root, PATH_REPORT, reportAfter)
            }
            val body = if (train) {
                "textbook=含层② pos=865 neg=216 features=1500\n" +
                    "model=$PATH_MODEL bytes=${newModelBytes.size} md5=${md5(newModelBytes)}\n" +
                    "corpus=${TrainingCorpus.PATH_OUT}\nkeep-veto keeps=29 purgeHits=0\nreport=$PATH_REPORT\n"
            } else {
                if (gateExit == 0) "> Task :app:testReleaseUnitTest\nBUILD SUCCESSFUL in 12s\n"
                else "> Task :app:testReleaseUnitTest\nFilterModelShippedTest FAILED\nBUILD FAILED in 12s\n"
            }
            logFile.parentFile.mkdirs()
            logFile.writeText(body, Charsets.UTF_8)
            return Run(if (train) trainExit else gateExit, body, false)
        }
    }

    private fun harness(
        root: File,
        fake: FakeGradle,
        parseModel: (String) -> FilterModel = { FilterModel(mapOf("t:总裁" to 9.0), FilterModel.DISABLED_THRESHOLD) }
    ) = Retrain.Session(
        root = root,
        cacheDir = File(root, "cache").apply { mkdirs() },
        logRoot = File(root, "logs").apply { mkdirs() },
        isWindows = false,
        runCmd = fake::run,
        now = { "2026-10-26T21:30" },
        parseModel = parseModel
    )

    private val beforeModel = FilterModel(emptyMap(), FilterModel.DISABLED_THRESHOLD)
    private val item = row("虚构条目")

    private fun review(root: File): ReviewSession {
        val ledger = File(root, ReviewLedger.PATH)
        var table = ReviewPurgeTable.derive(ReviewLedger.negativesOf(ReviewLedger.parse(ledger.readText())))
        return ReviewSession(
            Mod1Scoring(null, beforeModel), listOf(item), EvidenceIndex(emptyMap(), emptySet()),
            Writers({ ledger.readText() }, { ledger.writeText(it) }, { table }, { table = it }, { PurgeOutcome.Purged }),
            { emptySet() }, emptySet(), emptySet(),
            reviewGate = { ReviewGate.read(root, it) },
            now = { "2026-12-30T12:00" }
        )
    }

    @Test
    fun failedGateExplainsHowToRetryWithoutLosingTheReason() {
        val root = repoRoot()
        val s = review(root)
        val html = ReviewServer(s).render(null, runFake(root, s, exit = 1))
        assertTrue(html.contains("门槛②③"))
        assertTrue(html.contains("重试「重训 + 回测」"))
    }

    @Test
    fun phasesFollowActualCommandsAndCannotCancelOnceWritingStarts() {
        val root = repoRoot()
        val progress = Retrain.Progress()
        val phases = mutableListOf<Retrain.Phase>()
        val fake = FakeGradle(root)
        val runner = Retrain.Session(root, File(root, "cache"), File(root, "logs"),
            runCmd = { cmd, log ->
                phases += progress.phase
                assertFalse(progress.cancel())
                fake.run(cmd, log)
            },
            parseModel = { beforeModel }
        )
        val result = runner.retrain(beforeModel, emptyList(), emptyList(), progress)
        assertTrue(result.kept)
        assertEquals(listOf(Retrain.Phase.TRAINING, Retrain.Phase.BACKTEST), phases)
        assertEquals(Retrain.Phase.SAVING, progress.phase)
    }

    @Test
    fun `失败报告可多次只读核对且不挤掉首个结果页的操作资格`() {
        val root = repoRoot()
        val session = review(root)
        assertTrue(runFake(root, session).kept)
        var starts = 0
        val server = ReviewServer(session, executor = { it.run() }, retrain = {
            starts++
            runFake(root, session, exit = if (starts == 1) 1 else 0)
        })
        fun view(html: String) = html.substringAfter("data-view=\"").substringBefore('"').toLong()
        val job = view(server.render(null))
        assertEquals(202, server.startRetrain(job).code)
        val first = server.retrainStatus(job)
        assertEquals(200, first.code)
        assertTrue(first.body.contains("可以收工"))
        assertTrue(first.body.contains("门槛②③ 出包门") && first.body.contains("回退：三件工件"))
        val retry = view(first.body)
        assertEquals(409, server.retrainStatus(retry).code)
        assertEquals(409, server.retrainStatus(job, cancel = true).code)
        repeat(2) {
            val again = server.retrainStatus(job)
            assertEquals(200, again.code)
            assertEquals(first.body, again.body)
            assertFalse(again.canCancel)
        }
        assertEquals(1, starts)
        assertEquals(409, server.startRetrain(job).code)
        assertEquals(202, server.startRetrain(retry).code)
        assertEquals(409, server.retrainStatus(job).code)
        val passed = server.retrainStatus(retry)
        assertTrue(passed.body.contains("四道门槛全绿"))
        assertFalse(passed.body.contains("回退：三件工件"))
        assertEquals(passed, server.retrainStatus(retry))
        assertEquals(409, server.startRetrain(retry).code)
        assertEquals(409, server.retrainStatus(job).code)
        assertEquals(2, starts)
    }

    @Test
    fun `重查不恢复旧页写权且拉回重裁后不再返回上批报告`() {
        val root = repoRoot()
        val session = review(root)
        val server = ReviewServer(session, executor = { it.run() }, retrain = { runFake(root, session, exit = 1) })
        fun view(html: String) = html.substringAfter("data-view=\"").substringBefore('"').toLong()
        val job = view(server.render(null))
        assertEquals(202, server.startRetrain(job).code)
        val result = server.retrainStatus(job)
        val old = view(result.body)
        val current = view(server.render(null))
        assertEquals(200, server.retrainStatus(job).code)
        assertEquals(409, server.startRetrain(old).code)
        val key = java.net.URLEncoder.encode(item.key, "UTF-8")
        assertTrue(server.submit("/pull", "key=$key&view=$old") is Outcome.Failed)
        assertTrue(server.submit("/pull", "key=$key&view=$current") is Outcome.Advanced)
        assertEquals(409, server.retrainStatus(job).code)
        assertFalse(server.render(null).contains("回退：三件工件"))
    }

    @Test
    fun sameViewNeverRunsTwiceAndACancelledPreparationNeverTrains() {
        val root = repoRoot()
        val session = review(root)
        val tasks = mutableListOf<Runnable>()
        var starts = 0
        val server = ReviewServer(session, executor = { tasks.add(it) }, retrain = { progress ->
            starts++
            harness(root, FakeGradle(root)).retrain(beforeModel, emptyList(), emptyList(), progress)
        })
        fun view(html: String) = html.substringAfter("data-view=\"").substringBefore('"').toLong()
        val first = view(server.render(null))
        assertEquals(409, server.startRetrain(null).code)
        assertEquals(202, server.startRetrain(first).code)
        assertEquals(409, server.startRetrain(first).code)
        assertEquals(409, server.retrainStatus(first + 1, cancel = true).code)
        assertTrue(server.retrainStatus(first).canCancel)
        assertTrue(server.submit("/act", "key=1&view=$first") is Outcome.Failed)
        assertTrue(server.renderSearch(java.net.URI("/search?q=虚构")).contains("虚构"))
        assertFalse(server.retrainStatus(first, cancel = true).canCancel)
        tasks.single().run()
        tasks.clear()
        val response = server.retrainStatus(first)
        assertEquals(200, response.code)
        assertTrue(response.body.contains("已取消"))
        assertEquals(response, server.retrainStatus(first))
        assertFalse(File(root, Retrain.PATH_HISTORY).exists())
        assertEquals("OLD-MODEL", File(root, PATH_MODEL).readText())
        assertEquals(409, server.startRetrain(first).code)
        val retry = view(response.body)
        assertEquals(202, server.startRetrain(retry).code)
        tasks.single().run()
        val done = server.retrainStatus(retry)
        assertTrue(done.body.contains("可以收工"))
        assertEquals(409, server.startRetrain(retry).code)
        assertEquals(2, File(root, Retrain.PATH_HISTORY).readLines().size)
        assertEquals(2, starts)
    }

    @Test
    fun failedPreparationKeepsThePanelAndAllowsAnExplicitRetry() {
        val session = review(repoRoot())
        val server = ReviewServer(session, executor = { it.run() }, retrain = { error("私有路径") })
        val first = server.render(null).substringAfter("data-view=\"").substringBefore('"').toLong()
        server.startRetrain(first)
        val failed = server.retrainStatus(first)
        assertTrue(failed.body.contains("重试") && failed.body.contains("未裁 0"))
        assertFalse(failed.body.contains("私有路径"))
        assertEquals(failed, server.retrainStatus(first))
        assertEquals(409, server.startRetrain(first).code)
        val next = failed.body.substringAfter("data-view=\"").substringBefore('"').toLong()
        assertEquals(202, server.startRetrain(next).code)
    }

    @Test
    fun retryWithinOneMinuteCannotOverwriteThePreviousBackup() {
        val root = repoRoot()
        val session = review(root)
        val first = runFake(root, session)
        val next = runFake(root, session, exit = 1)
        assertFalse(first.backupDir == next.backupDir)
        assertEquals("OLD-MODEL", File(first.backupDir, PATH_MODEL).readText())
        assertEquals("NEW-MODEL", File(next.backupDir, PATH_MODEL).readText())
    }

    @Test
    fun failedBacktestLaunchAfterWritingRollsBackAndKeepsTheRetryAvailable() {
        val root = repoRoot()
        val before = Retrain.snapshot(root)
        val fake = FakeGradle(root)
        val progress = Retrain.Progress()
        val runner = Retrain.Session(root, File(root, "cache"), File(root, "logs"),
            runCmd = { cmd, log ->
                if (progress.phase == Retrain.Phase.BACKTEST) throw java.io.IOException("模拟启动失败")
                fake.run(cmd, log)
            }
        )
        val result = runner.retrain(beforeModel, emptyList(), emptyList(), progress)
        assertEquals(Retrain.Gate.APP_TESTS, result.gate)
        assertTrue(result.rolledBack)
        assertEquals(before, Retrain.snapshot(root))
        assertFalse(File(root, Retrain.PATH_HISTORY).exists())
    }

    private fun runFake(root: File, session: ReviewSession, exit: Int = 0) =
        harness(root, FakeGradle(root, gateExit = exit))
            .retrain(beforeModel, session.rowsSnapshot(), session.batchSnapshot())

    @Test
    fun `首次通过当页即绿且刷新重开都认本批`() {
        val root = repoRoot()
        val s = review(root)
        val server = ReviewServer(s)
        assertFalse(s.panel().clear)
        assertTrue(s.panel().retrainReady)
        val result = runFake(root, s)
        assertTrue(result.kept)
        val html = server.render(null, result)
        assertTrue("本次结果当页须生效", html.contains("可以收工"))
        assertTrue(server.render(null).contains("可以收工"))
        assertTrue(review(root).panel().clear)
        assertTrue(html.contains("候选模型") && html.contains("未验收"))
    }

    @Test
    fun `开窗绿拉回后不改判仍绿而改判清空队列立即待回测`() {
        val root = repoRoot()
        assertTrue(runFake(root, review(root)).kept)
        val s = review(root)
        assertTrue(s.panel().clear)
        s.pullBack(item.key)
        assertTrue(s.actKey("1") is Outcome.Notice)
        assertTrue(s.panel().clear)
        s.pullBack(item.key)
        assertTrue(s.actKey("3") is Outcome.NeedConfirm)
        assertTrue(s.confirm() is Outcome.Advanced)
        assertTrue(s.panel().retrainReady)
        assertFalse("旧绿不得放行新批次", s.panel().clear)
        assertTrue(ReviewServer(s).render(null).contains("本批待回测"))
        assertFalse(review(root).panel().clear)
        assertTrue(runFake(root, s).kept)
        assertTrue(s.panel().clear)
        assertTrue(review(root).panel().clear)
    }

    @Test
    fun `新批失败回退到旧绿时仍需回测且允许重试`() {
        val root = repoRoot()
        assertTrue(runFake(root, review(root)).kept)
        val s = review(root)
        val prior = Retrain.snapshot(root)
        s.pullBack(item.key)
        s.actKey("3")
        s.confirm()
        val result = runFake(root, s, exit = 1)
        assertFalse(result.kept)
        assertEquals(prior, Retrain.snapshot(root))
        val html = ReviewServer(s).render(null, result)
        assertFalse("回退不通过本批", html.contains("可以收工"))
        assertTrue(s.panel().retrainReady)
        assertFalse(review(root).panel().clear)
    }

    @Test
    fun `同批重试失败仍按已保留的有效报告判断并清楚显示失败`() {
        val root = repoRoot()
        val s = review(root)
        assertTrue(runFake(root, s).kept)
        val result = runFake(root, s, exit = 1)
        assertTrue(result.rolledBack)
        val html = ReviewServer(s).render(null, result)
        assertTrue(html.contains("本轮旧词表重训没收口") && html.contains("已按「磁盘被改写」回退"))
        assertTrue(s.panel().clear)
        assertTrue(review(root).panel().clear)
    }

    @Test
    fun `历史同模型但未绑定批次和报告时不得放行`() {
        val root = repoRoot()
        assertTrue(runFake(root, review(root)).kept)
        writeAt(root, PATH_REPORT, reportAfter)
        assertFalse(review(root).panel().clear)
    }

    @Test
    fun `刷新逐一核对模型报告与完整历史`() {
        val root = repoRoot()
        assertTrue(runFake(root, review(root)).kept)
        val s = review(root)
        for (rel in listOf(PATH_MODEL, PATH_REPORT, Retrain.PATH_HISTORY)) {
            val f = File(root, rel)
            val valid = f.readText()
            f.writeText(if (rel == Retrain.PATH_HISTORY) valid + valid.trimEnd().substringAfterLast('\n') + "\n"
                else "changed\n$valid")
            assertFalse(rel, s.panel().clear)
            assertFalse(rel, review(root).panel().clear)
            f.writeText(valid)
            assertTrue(rel, s.panel().clear)
        }
    }

    @Test
    fun `回测期间台账变化或盘面与训练读数不符时拒绝留用`() {
        for (rel in listOf(ReviewLedger.PATH, PATH_MODEL, PATH_REPORT)) {
            val root = repoRoot()
            val pre = Retrain.snapshot(root)
            val result = harness(root, FakeGradle(root)) {
                File(root, rel).apply {
                    if (rel == PATH_REPORT) writeText(readText().replace(md5(newModelBytes), "0".repeat(32)))
                    else appendText("changed")
                }
                beforeModel
            }.retrain(beforeModel, emptyList(), emptyList())
            assertFalse(rel, result.kept)
            assertTrue(rel, result.rolledBack)
            assertEquals(pre, Retrain.snapshot(root))
            assertFalse(File(root, Retrain.PATH_HISTORY).exists())
            if (rel == ReviewLedger.PATH) assertTrue(File(root, rel).readText().endsWith("changed"))
        }
    }
    private val flowRows = listOf(row("总裁爱上我"), row("志愿军"), row("旧总裁", live = false))

    /** 全绿的批次：一条有特征且被新模型认下、一条留、一条形态退（不进分母） */
    private val batchGreen = listOf(
        VerdictRow("总裁爱上我", "2020", Verdict.NOTRED),
        VerdictRow("志愿军", "2020", Verdict.KEEP),
        VerdictRow("某种形态", "2020", Verdict.FORM_REJECT)
    )

    /**
     * 有片段、但新模型一片权重都没学到（score 恒 0.5）的批次：门槛④ 必须红。
     * 题名刻意避开 `harness` 默认新模型里的「总裁」——用了它这道闸就会真的吸收掉，红条用例变成假绿。
     */
    private val batchRed = listOf(VerdictRow("血色长桥", "2020", Verdict.NOTRED))

    @Test
    fun `出包门红则三件工件与训练前逐一相等`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        val r = harness(root, FakeGradle(root, gateExit = 1)).retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.APP_TESTS, r.gate)
        assertTrue("门槛②③ 失败必须回退", r.rolledBack)
        assertEquals("出包门红的时候不许留下新模型", "OLD-MODEL", File(root, PATH_MODEL).readText(Charsets.UTF_8))
        assertEquals("OLD-CORPUS", File(root, TrainingCorpus.PATH_OUT).readText(Charsets.UTF_8))
        assertEquals(report, File(root, PATH_REPORT).readText(Charsets.UTF_8))
        assertEquals(pre, Retrain.snapshot(root))
        assertFalse("被回退的那次不写历史行", File(root, Retrain.PATH_HISTORY).exists())
        assertTrue(r.backupDir, File(r.backupDir).isDirectory)
        assertTrue("红条要能贴出失败的门槛", Retrain.html(r).contains(Retrain.Gate.APP_TESTS.label))
        assertTrue("红条要贴日志尾部给人看", Retrain.html(r).contains("FilterModelShippedTest"))
    }

    @Test
    fun `吸收闸红时还原并且未吸收条目进红条`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        val r = harness(root, FakeGradle(root)).retrain(beforeModel, flowRows, batchRed)
        assertEquals(Retrain.Gate.ABSORPTION, r.gate)
        assertEquals(1, r.absorption!!.unabsorbed.size)
        assertTrue(r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        val html = Retrain.html(r)
        assertTrue("未吸收清单要点名题名", html.contains("血色长桥"))
        assertTrue("要给出可原地重试的备份目录", html.contains(r.backupDir))
    }

    @Test
    fun `层二红而不要不进门槛四的分母且在第 4 块单独列一行`() {
        val root = repoRoot()
        val batch = batchGreen + VerdictRow("红而不要的那部", "2020", Verdict.RED_REJECT)
        val r = harness(root, FakeGradle(root)).retrain(beforeModel, flowRows, batch)
        assertEquals("层② 不进教材，模型学不会它不算门槛④ 失败：gate=${r.gate}", Retrain.Gate.NONE, r.gate)
        assertFalse(r.rolledBack)
        assertEquals(listOf("红而不要的那部"), r.absorption!!.excludedFromModel)
        val html = Retrain.html(r)
        assertTrue("第 4 块要有一行讲清层② 的去处：$html", html.contains("层② 不进教材"))
        assertTrue("排除桶也要点名题名：$html", html.contains("红而不要的那部"))
    }

    @Test
    fun `train 一个字节都没写时不回退也不写历史`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        val r = harness(root, FakeGradle(root, writesArtifacts = false, trainExit = 1))
            .retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.TRAIN, r.gate)
        assertFalse("磁盘没动就不需要回退（spec §11.4）", r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        assertFalse(File(root, Retrain.PATH_HISTORY).exists())
        assertEquals(1, r.trainCalls)
        assertEquals(0, r.gateCalls)
        assertTrue(Retrain.html(r).contains("磁盘没动过"))
    }

    @Test
    fun `退出码非零但磁盘被改写仍然按磁盘回退`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        // writesArtifacts=true 且 trainExit=1：假 gradle 在退出码非零时不写工件，
        // 这里改用「先写成功、再由外层把退出码报成 1」的第三种开关组合
        val fake = FakeGradle(root, trainExit = 0)
        val forced = Retrain.Session(
            root = root,
            cacheDir = File(root, "cache").apply { mkdirs() },
            logRoot = File(root, "logs").apply { mkdirs() },
            isWindows = false,
            runCmd = { cmd, log -> fake.run(cmd, log).copy(code = 1) },
            now = { "2026-10-26T21:30" },
            parseModel = { FilterModel(mapOf("t:总裁" to 9.0), FilterModel.DISABLED_THRESHOLD) }
        )
        val r = forced.retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.TRAIN, r.gate)
        assertTrue("不信退出码，信磁盘", r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        assertEquals(0, r.gateCalls)
    }

    @Test
    fun `四道门槛全绿时新工件留下且历史多一行`() {
        val root = repoRoot()
        val r = harness(root, FakeGradle(root)).retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.NONE, r.gate)
        assertTrue(r.kept)
        assertEquals(1, r.trainCalls)
        assertEquals(1, r.gateCalls)
        assertEquals("NEW-MODEL", File(root, PATH_MODEL).readText(Charsets.UTF_8))
        val history = File(root, Retrain.PATH_HISTORY).readText(Charsets.UTF_8)
        val lines = history.trimEnd('\n').split('\n')
        assertEquals(2, lines.size)
        assertEquals(Retrain.HEADER, lines.first())
        val cells = lines[1].split('\t')
        assertEquals(r.readout!!.md5, cells[1])
        assertEquals(r.readout!!.md5, md5(File(root, PATH_MODEL).readBytes()))
        assertEquals("865", cells[4])
        assertEquals("2", cells[7])
        assertEquals("0", cells[8])
        assertEquals("19", cells[9])
        assertEquals(1, cells[10].toInt())
        assertEquals(1, cells[11].toInt())
        assertTrue(Retrain.gateGreen(history, r.readout!!.md5))
        assertEquals(871, r.textbookBefore!!.pos)
        assertEquals(865, r.textbookAfter!!.pos)
        assertEquals(listOf(mergeKey("总裁爱上我", "2020")), r.deltas!!.entered)
        assertEquals(1, r.deltas!!.controlNew)
    }

    @Test
    fun `第二次成功只往历史表追加一行`() {
        val root = repoRoot()
        val fake = FakeGradle(root)
        harness(root, fake).retrain(beforeModel, flowRows, batchGreen)
        val first = File(root, Retrain.PATH_HISTORY).readText(Charsets.UTF_8)
        harness(root, fake).retrain(beforeModel, flowRows, batchGreen)
        val second = File(root, Retrain.PATH_HISTORY).readText(Charsets.UTF_8)
        assertTrue("旧行一个字都不动：$second", second.startsWith(first))
        assertEquals(3, second.trimEnd('\n').split('\n').size)
    }

    @Test
    fun `备份目录名不带冒号且三件旧工件与两份日志都在`() {
        val root = repoRoot()
        val r = harness(root, FakeGradle(root, gateExit = 1)).retrain(beforeModel, flowRows, batchGreen)
        val dir = File(r.backupDir)
        assertEquals(File(root, "logs/pre-train-2026-10-26T21-30"), dir)
        listOf(PATH_MODEL, TrainingCorpus.PATH_OUT, PATH_REPORT).forEach { rel ->
            assertTrue("备份里要有 $rel", File(dir, rel).isFile)
        }
        assertTrue(File(dir, "train.log").isFile)
        assertTrue(File(dir, "app-gates.log").isFile)
    }

    @Test
    fun `读数解析失败按门槛失败处理并回退`() {
        val root = repoRoot()
        val pre = Retrain.snapshot(root)
        // train 退出 0、写了盘，但 stdout 里没有 features= —— 读数坏了不能往下走
        val broken = Retrain.Session(
            root = root,
            cacheDir = File(root, "cache").apply { mkdirs() },
            logRoot = File(root, "logs").apply { mkdirs() },
            isWindows = false,
            runCmd = { cmd, log ->
                val train = cmd.contains(Retrain.TRAIN_TASKS.single())
                if (train) {
                    writeAt(root, PATH_MODEL, "NEW-MODEL")
                    writeAt(root, TrainingCorpus.PATH_OUT, "NEW-CORPUS")
                    writeAt(root, PATH_REPORT, reportAfter)
                    Run(0, "textbook=含层② pos=865 neg=216\n", false)
                } else Run(0, "BUILD SUCCESSFUL\n", false)
            },
            now = { "2026-10-26T21:30" },
            parseModel = { FilterModel(mapOf("t:总裁" to 9.0), FilterModel.DISABLED_THRESHOLD) }
        )
        val r = broken.retrain(beforeModel, flowRows, batchGreen)
        assertEquals(Retrain.Gate.READOUT, r.gate)
        assertTrue(r.rolledBack)
        assertEquals(pre, Retrain.snapshot(root))
        assertFalse(File(root, Retrain.PATH_HISTORY).exists())
        assertTrue(Retrain.html(r).contains("features"))
    }
}
