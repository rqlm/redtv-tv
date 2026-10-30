package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.InvocationTargetException

/**
 * spec §13.3 冒烟②的常驻化：同一份库、同一条符合度复审线（0.25），两条不复用读取与渲染路径的实现
 * （报告侧 `ScoreLibrary` 的 markdown、闭环侧 `LibrarySource` + `Q6Report.align` 的行集合）
 * 必须给出同一批条目。对不上就是有一边错了。
 *
 * 成色要写清（B12-fix1 / N-2）：两侧现在**共吃同一个 `Mod1Scoring`**，所以这里互校的是
 * SQL 取值路径、列宽与 md 版式、阈值方向，不再是「两套模型实现给出同一个分数」——
 * 那句设计意图在 B12 之前成立，之后不成立，注释不许继续挂着它。
 *
 * B12 之后两侧分数的语义都是**符合度**（越大越像红色），判退是 `fit <= threshold`；
 * 夹具里的旧 n-gram 模型只当 `Mod1Scoring` 的题名兜底通道用（scorer=null，退化路径与盒子一致）。
 */
class Q6ReportTest {

    @JvmField @Rule val tmp = TemporaryFolder()

    /** 按 ScoreLibrary.renderMarkdown 的真实版式造的最小报告（符合度语义：判退线、明细升序、无命中片段） */
    private fun report(
        live: Int, tomb: Int, threshold: String, control: Int, rows: List<String>
    ): String = buildString {
        append("# Q6 全库模型打分表（交人工复审）\n\n")
        append("- 库：`redtv.db` 活条目 ").append(live).append(" 部、墓碑 ").append(tomb).append(" 部\n")
        append("- 复审线 符合度 ≤ ").append(threshold).append("：不保留 **").append(rows.size).append(" 部**（占活条目 1.7%）\n\n")
        append("## 1. 档位计数（放行线在这张表上画）\n\n| 阈值 | 不保留部数 | 占活条目 |\n|---|---|---|\n")
        append("| 0.0500 | 666 | 88.8% |\n")
        append("\n## 2. 不保留明细（共 ").append(rows.size).append(" 部，符合度升序）\n\n")
        if (rows.isEmpty()) append("本轮无条目。\n") else {
            append("| # | id | 题名 | 年份 | 来源分类 | 分数 | 命中片段 |\n|---|---|---|---|---|---|---|\n")
            rows.forEach { append(it).append('\n') }
        }
        append("\n## 3. 反向对照：已清退墓碑侧（模型成熟度读数）\n\n")
        append("墓碑共 ").append(tomb).append(" 部，同一条码路径、同一复审线下命中 **").append(control).append(" 部**（命中率 50.0%）。\n")
        if (control > 0) {
            append("### 反向对照明细（前 ").append(control).append(" 条）\n\n")
            append("| # | id | 题名 | 年份 | 来源分类 | 分数 | 命中片段 |\n|---|---|---|---|---|---|---|\n")
            (1..control).forEach { append("| ").append(it).append(" | 900").append(it).append(" | 墓碑 |  |  | 0.0100 | — |\n") }
        }
    }

    @Test
    fun `§2 明细只取第二节不把反向对照的墓碑混进来`() {
        val md = report(3, 2, "0.2500", 2,
            listOf("| 1 | 11 | 甲 | 2001 |  | 0.0500 | — |", "| 2 | 22 | 乙 |  |  | 0.1200 | — |"))
        val v = Q6Report.parse(md, 0.25)
        assertEquals(setOf(11L, 22L), v.suspectIds)
        assertEquals(3, v.live)
        assertEquals(2, v.tomb)
        assertEquals(2, v.controlHit)
    }

    @Test
    fun `本轮无条目那行就是零存疑而不是解析失败`() {
        val v = Q6Report.parse(report(3, 2, "0.2500", 0, emptyList()), 0.25)
        assertTrue("§2 写「本轮无条目。」时集合必须为空", v.suspectIds.isEmpty())
        assertEquals(0, v.controlHit)
    }

    @Test
    fun `读不到活条目那行就报错而不是回 0`() {
        val broken = report(3, 2, "0.2500", 0, emptyList())
            .replace("活条目 3 部、墓碑 2 部", "活条目 ?? 部、墓碑 2 部")
        val e = assertThrows(IllegalArgumentException::class.java) { Q6Report.parse(broken, 0.25) }
        assertTrue(e.message!!.contains("活条目"))
    }

    @Test
    fun `报告阈值与期望线不符就不许当成本轮复审线用`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Q6Report.parse(report(3, 2, "0.8500", 0, emptyList()), 0.25)
        }
        assertTrue("报错要报出两个数：${e.message}", e.message!!.contains("0.85") && e.message!!.contains("0.25"))
    }

    @Test
    fun `读不到复审线那行就点名新版式而不是回默认`() {
        val broken = report(3, 2, "0.2500", 0, emptyList())
            .replace("- 复审线 符合度 ≤ 0.2500", "- 复审线 score ≥ 0.9000")
        val e = assertThrows(IllegalArgumentException::class.java) { Q6Report.parse(broken, 0.25) }
        assertTrue("要点名新行头：${e.message}", e.message!!.contains("复审线 符合度 ≤"))
    }

    @Test
    fun `活加墓碑对不上库行数就点名差的那几行`() {
        val rows = listOf(
            row(1, "甲", "2001", live = true), row(2, "乙", null, live = true),
            row(3, "丙", "2003", live = false), row(4, "丁", "2004", live = true)
        )
        val md = report(3, 2, "0.2500", 0, emptyList())   // 报告说共 5 行，库里 4 行
        val problems = Q6Report.align(Q6Report.parse(md, 0.25), rows, flatScoring)
        assertTrue("要报出行数差：$problems", problems.any { it.contains("行数") && it.contains("5") && it.contains("4") })
    }

    /**
     * 总数相等、只在「活/墓碑」这一维错位的情形必须单独点名。
     * 这条是 Step 6 里 X4（删掉 `a.live != b.live` 那条比较）的牙——上一条只动总数，删掉这一维照样绿。
     */
    @Test
    fun `总数相等但活这一维错位也要单独点名`() {
        val rows = listOf(
            row(1, "甲", "2001", live = true), row(2, "乙", null, live = true),
            row(3, "丙", "2003", live = false), row(4, "丁", "2004", live = false)
        )                                            // 闭环侧：活 2 + 墓碑 2 = 4
        val md = report(3, 1, "0.2500", 0, emptyList())   // 报告侧：活 3 + 墓碑 1 = 4，总数一样
        val problems = Q6Report.align(Q6Report.parse(md, 0.25), rows, flatScoring)
        assertEquals("只许报活条目这一维：$problems",
            listOf("活条目数对不上：报告侧 3、闭环侧 2"), problems)
    }

    /**
     * 墓碑（反向对照）命中数是「模型成熟度」那条读数，也是判据，不许漂。
     * 这条是 X6（删掉 `a.controlHit != b.controlHit`）的牙。
     */
    @Test
    fun `墓碑对照命中数对不上也要点名`() {
        val rows = listOf(row(7, "甲", "2001", live = false))
        val md = report(0, 1, "0.2500", 2, emptyList())   // 报告说命中 2 部；闭环侧同一判据数到 0
        val problems = Q6Report.align(Q6Report.parse(md, 0.25), rows, flatScoring)
        assertEquals("只许报墓碑命中这一维：$problems",
            listOf("反向对照命中数对不上：报告侧 2、闭环侧 0"), problems)
    }

    /**
     * 「逐行对齐」这句话的证物：两侧条数一样、只在集合成员上错位，也必须点名。
     * 这条是 X5（只比 `suspectIds.size`）的牙——只比数会把它当成对得上。
     * 新语义下「像红」才是存疑：`非红甲` 这个名字在兜底通道里就是 **不符合**（fit≈0），
     * 闭环侧收它进存疑集合；报告侧却只列了 id 22——同名不同集合，必须报不齐。
     */
    @Test
    fun `同数不同集合不许当成对得上`() {
        val rows = listOf(
            row(11, "非红甲", "2001", live = true),    // 闭环侧：命中 t:非红（fit≈0）→ 进存疑集合
            row(22, "乙丙丁", "2002", live = true)     // 兜底通道 0.5 → fit 0.5，不进
        )
        // 报告侧：活 2 + 墓碑 0；§2 只列 id 22（同样 1 条，但和闭环侧的 11 不是同一条）
        val md = report(2, 0, "0.2500", 0, listOf("| 1 | 22 | 乙丙丁 | 2002 |  | 0.2000 | — |"))
        val problems = Q6Report.align(Q6Report.parse(md, 0.25), rows, hitScoring)
        assertEquals("只许报存疑集合这一维：$problems",
            listOf("存疑条目逐行不齐：报告侧 1 条、闭环侧 1 条；只在报告侧 [22]、只在闭环侧 [11]"), problems)
    }

    /**
     * 报告侧与闭环侧是两条不复用的读取/渲染路径（打分器自 B12 起同源，见类头注释），
     * 本任务两边必须**同一口径**接简介。
     * 这两条用「只有 `d:` 权重的兜底通道 + 一条 ≥30 有效字的简介」把差异放大到必然：
     * 闭环侧只要有一处还只喂题名，`align` 就会报不齐。
     */
    @Test
    fun `align 闭环侧的存疑集合也要按简介打分`() {
        val rows = listOf(row(11, "甲乙丙丁戊", "2001", live = true, description = longSynopsis))
        val md = report(1, 0, "0.2500", 0, listOf("| 1 | 11 | 甲乙丙丁戊 | 2001 |  | 0.0001 | — |"))
        val problems = Q6Report.align(Q6Report.parse(md, 0.25), rows, synopsisScoring)
        assertEquals("闭环侧没把简介交给模型（报告侧 vs 闭环侧）：$problems", emptyList<String>(), problems)
    }

    @Test
    fun `align 闭环侧的反向对照也要按简介打分`() {
        val rows = listOf(row(12, "甲乙丙丁戊", "2001", live = false, description = longSynopsis))
        val md = report(0, 1, "0.2500", 1, emptyList())
        val problems = Q6Report.align(Q6Report.parse(md, 0.25), rows, synopsisScoring)
        assertEquals("墓碑侧没把简介交给模型：$problems", emptyList<String>(), problems)
    }

    /**
     * 简介短于路由闸（30 有效字）时，闭环侧与报告侧都退回题名兜底通道——
     * 这条钉的是「通道选择由同一条 FilterRouter 判据做出，两侧不可能各走各的」。
     */
    @Test
    fun `短简介两侧同走题名兜底`() {
        val rows = listOf(row(13, "非红丙", "2001", live = true, description = "一句话都没有。"))
        val md = report(1, 0, "0.2500", 0, listOf("| 1 | 13 | 非红丙 | 2001 |  | 0.0000 | — |"))
        val problems = Q6Report.align(Q6Report.parse(md, 0.25), rows, hitScoring)
        assertEquals("短简介兜底通道两侧必须同判：$problems", emptyList<String>(), problems)
    }

    @Test
    fun `两条实现对同一份 asset 库给出同一批存疑条目`() {
        val db = trainerRepoFile(TrainingCorpus.PATH_DB)
        // 一律开副本：readTitles 自己会复制，但 LibrarySource.connect 是就地开库，
        // 在工作树里跑出 -wal/-shm 边车就是给 git 添乱（.gitignore 挡得住，验收挡不住）。
        val copy = File(tmp.root, "asset-copy.db")
        db.copyTo(copy, overwrite = true)
        val out = File(tmp.root, "q6").apply { mkdirs() }
        runScoreLibraryMain(arrayOf("--db", copy.path, "--out", out.path, "--threshold", "0.25"))
        val view = Q6Report.parse(File(out, "q6_review_table.md").readText(Charsets.UTF_8), 0.25)
        val rows = LibrarySource.readRows(copy)
        // 与报告侧 main() 同一加载口：随包 ONNX 就位就走模型通道，读不到就逐位退回题名兜底
        val scoring = Mod1Scoring.load(File("."))
        val problems = Q6Report.align(view, rows, scoring)
        assertEquals("两条实现不一致（报告侧 vs 闭环侧）：$problems", emptyList<String>(), problems)
        // 与「生产同一判据的朴素计数」对一次账：align 里那份「有意重复」的表达式不许各漂各的
        val fit = rows.associate { it.key to scoring.score(it.title, it.description) }
        assertEquals(rows.count { it.live && fit.getValue(it.key) <= 0.25 }, view.suspectIds.size)
        assertEquals(rows.count { !it.live && fit.getValue(it.key) <= 0.25 }, view.controlHit)
        // N-3：模型必须在场。出厂 `filter_model.txt` 一个负权重都没有 ⇒ 题名兜底通道的符合度恒 ≤ 0.5，
        // 所以「有一条活条目 > 0.5」只可能是随包 ONNX 打出来的。没有这一行，`Mod1Scoring.load`
        // 静默退成 `scorer = null`（读不到资产那条路）时上面两条照样全绿，整轮绿就建立在没人查过模型上。
        assertTrue("活条目里没有一条符合度 > 0.5 ⇒ 模型没在场，分数全走了题名兜底通道",
            rows.any { it.live && fit.getValue(it.key) > 0.5 })
        // R7：Retrain 的两个字面量档位钉的是旧 n-gram 非红置信度口径（retrain_history.tsv 的生成线），
        // 与本轮切到符合度的复审/报告口径**不同源**——数值被本任务重语义化就是历史行作废。
        assertEquals(0.90, Retrain.LINE_090, 1e-9)
        assertEquals(0.75, Retrain.LINE_075, 1e-9)
    }

    private fun row(id: Long, title: String, year: String?, live: Boolean, description: String = "") = VideoRow(
        id = id.toString(), title = title, year = year, category = "", typeName = "",
        sourceName = "", description = description, episodeCount = 1, lineCount = 1, createTime = 0L,
        live = live, fromDevice = false
    )

    /**
     * 反射调 `ScoreLibrary.kt` 的顶层 `main`（报告侧的真实生成入口，一行都不改它）。
     * 非直调的原因写在 Task 8 开头的「为什么本任务还要落一个生产侧解析口」那段：
     * 同包里有 `TrainMain.kt` 的另一份同签名顶层 `main`，裸调是重载歧义、`ScoreLibraryKt` 又不是 Kotlin 标识符。
     */
    private fun runScoreLibraryMain(args: Array<String>) {
        val m = Class.forName("com.redtv.tv.trainer.ScoreLibraryKt")
            .getMethod("main", Array<String>::class.java)
        try {
            m.invoke(null, args)
        } catch (e: InvocationTargetException) {
            throw e.targetException   // 让 require 的 IllegalArgumentException 原样露出来，别裹成反射异常
        }
    }

    /**
     * 放一个永远命中不到的 n-gram：兜底通道 z=0 → sigmoid 0.5 → 符合度 0.5，判退线外——
     * 夹具里存疑集合只由活/墓碑维度决定。
     * （不能用空权重表：`FilterModel.suspectOf` 对空表返回未打分 -1.0，`FilterRouter` 把它原样
     * 透传成 fit=-1.0，反而条条过线，夹具意图会静默反掉。）
     */
    private val flatModel: FilterModel =
        FilterModel(mapOf("t:永不命中词" to 5.0), FilterModel.DISABLED_THRESHOLD)
    private val flatScoring = Mod1Scoring(null, flatModel)

    /** 兜底通道命中 `非红` 顶到非红置信度≈1.0＝符合度≈0：夹具里存疑集合只由「谁带这个词」决定 */
    private val hitScoring = Mod1Scoring(null, FilterModel(mapOf("t:非红" to 20.0), FilterModel.DISABLED_THRESHOLD))

    /** 只有 `d:` 一片权重的兜底通道：不喂简介就永远停在符合度 0.5，喂了够长的简介符合度必然贴 0 */
    private val synopsisScoring = Mod1Scoring(null, FilterModel(mapOf("d:乡下" to 9.0), FilterModel.DISABLED_THRESHOLD))

    /** 32 个有效字，过 `FilterFeatures.DESC_MIN_CHARS`（30）这道路由闸 */
    private val longSynopsis = "乡下出生的少年十岁进城打工，二十年后再回故乡，母亲那间面馆已经关了门。"
}
