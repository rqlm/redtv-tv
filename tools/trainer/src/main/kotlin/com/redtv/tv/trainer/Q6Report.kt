package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import java.util.Locale

/**
 * 读 `scoreLibrary` 那份 markdown 的**只读**解析口（spec §13.3 冒烟②）。
 *
 * 存在的理由只有一条：报告侧和闭环侧是两份独立实现，得有个地方把它们摆到一张桌子上比。
 * 这里不重算任何分数——`FilterModel` 才是打分的地方。
 */
object Q6Report {

    data class View(
        val threshold: Double,
        val live: Int,
        val tomb: Int,
        val suspectIds: Set<Long>,
        val controlHit: Int
    )

    private val LIB_LINE = Regex("活条目 (\\d+) 部、墓碑 (\\d+) 部")
    private val LINE_HEAD = Regex("- 复审线 score ≥ ([0-9.]+)")
    private val CONTROL_LINE = Regex("同一条码路径、同一复审线下命中 \\*\\*(\\d+) 部\\*\\*")
    private val DETAIL_ROW = Regex("^\\| \\d+ \\| (\\d+) \\|", RegexOption.MULTILINE)

    fun parse(md: String, expectThreshold: Double): View {
        val line = LINE_HEAD.find(md)?.groupValues?.get(1)
            ?: throw IllegalArgumentException("报告里没有「复审线 score ≥」那行：版式变了，别硬取")
        val threshold = line.toDoubleOrNull()
            ?: throw IllegalArgumentException("复审线那行读不出数：[$line]")
        require(threshold == expectThreshold) {
            "报告是阈值 $threshold 上跑的，不是期望的 $expectThreshold：重跑 scoreLibrary，别拿别的线比"
        }
        val lib = LIB_LINE.find(md)?.groupValues
            ?: throw IllegalArgumentException("报告里没有「活条目 N 部、墓碑 M 部」那行")
        val control = CONTROL_LINE.find(md)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw IllegalArgumentException("报告 §3 里没有「命中 **N 部**」那行")
        // §2 与 §3 行版式完全相同，先切节再扫——扫全文会把墓碑明细混进存疑集合
        val sec2 = md.substringAfter("## 2. 不保留明细").substringBefore("## 3. 反向对照")
        val ids = DETAIL_ROW.findAll(sec2).map { it.groupValues[1].toLong() }.toSet()
        return View(
            threshold = threshold,
            live = lib[1].toInt(),
            tomb = lib[2].toInt(),
            suspectIds = ids,
            controlHit = control
        )
    }

    /**
     * 闭环侧的现算：与报告侧（`ScoreLibrary`）**同一口径**把题名 + 简介一起交给模型，
     * 只改一边就会在这里当场报不齐——那是这两份独立实现互校的设计意图。
     * 空清单＝两条实现对得上；非空＝逐条点名，一条都不许吞。
     */
    fun align(r: View, rows: List<VideoRow>, m: FilterModel): List<String> = problemsOf(
        r,
        View(
            threshold = r.threshold,
            live = rows.count { it.live },
            tomb = rows.count { !it.live },
            suspectIds = rows.filter { it.live && m.score(FilterInput(it.title, it.description)) >= r.threshold }
                .map { it.numericId }.toSet(),
            controlHit = rows.count { !it.live && m.score(FilterInput(it.title, it.description)) >= r.threshold }
        )
    )

    /** 与 `Retrain` 的生产计数对一次账：集合大小 == 计数，挡住重键把明细挤掉 */
    fun problemsOf(a: View, b: View): List<String> = ArrayList<String>().apply {
        val totalA = a.live + a.tomb
        val totalB = b.live + b.tomb
        if (totalA != totalB) {
            add("库行数对不上：报告侧 $totalA 行（活 ${a.live}+墓碑 ${a.tomb}）、闭环侧 $totalB 行。" +
                "闭环侧把「既非活也非墓碑」的行（拦停 status=0）也算进墓碑维，报告侧只认 deleted=1；" +
                "差 ${totalA - totalB} 行就按这个口径去库里数，别放宽断言")
        }
        if (a.live != b.live) add("活条目数对不上：报告侧 ${a.live}、闭环侧 ${b.live}")
        if (a.suspectIds != b.suspectIds) {
            val onlyReport = (a.suspectIds - b.suspectIds).sorted().take(5)
            val onlyLoop = (b.suspectIds - a.suspectIds).sorted().take(5)
            add("存疑条目逐行不齐：报告侧 ${a.suspectIds.size} 条、闭环侧 ${b.suspectIds.size} 条；" +
                "只在报告侧 $onlyReport、只在闭环侧 $onlyLoop")
        }
        if (a.controlHit != b.controlHit) add("反向对照命中数对不上：报告侧 ${a.controlHit}、闭环侧 ${b.controlHit}")
    }

    /** 给人看的一行读数（`--crosscheck` 式实跑记录用，不写盘） */
    fun format(v: View): String = "q6 live=${v.live} tomb=${v.tomb} threshold=${f4(v.threshold)} " +
        "suspects=${v.suspectIds.size} controlHit=${v.controlHit}"

    private fun f4(v: Double) = String.format(Locale.US, "%.4f", v)
}
