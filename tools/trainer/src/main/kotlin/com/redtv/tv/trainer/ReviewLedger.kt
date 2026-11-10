package com.redtv.tv.trainer

import com.redtv.tv.core.common.VideoNormalizer

/**
 * 台账 `labels.tsv` 的一行。列序沿用现有文件：`pool id title year synmatch verdict note labeled_at`。
 *
 * `lineNo` 是**整份文本的 1 基行号**（含注释与表头），就地改写全靠它定位。切行口径只许一种：
 * `split("\n")`——`lines()` 会丢掉尾部空行，追加位置就会算错一位，把最后一行盖掉。
 */
data class LedgerRow(
    val pool: String,
    val id: String,
    val title: String,
    val year: String,
    val synmatch: String,
    val verdict: Verdict,
    val note: String,
    val labeledAt: String,
    val lineNo: Int
) {
    val key: String get() = mergeKey(title, year.ifBlank { null })
}

sealed class LedgerOutcome {
    data class Written(val text: String, val lineNo: Int, val appended: Boolean) : LedgerOutcome()
    object AlreadyRuled : LedgerOutcome()
    data class DuplicateRows(val key: String, val lineNos: List<Int>) : LedgerOutcome()
}

/** 台账读写（spec §9.1/§9.2）：纯字符串进出，落盘在调用方 */
object ReviewLedger {

    const val PATH = TrainingCorpus.PATH_LABELS
    const val POOL = "E"

    /** 简介比对这一列本轮一律"未比"：SynopsisGate 在 app 模块且 import 了 Android Context，编不进 trainer */
    const val SYN_UNCHECKED = "未比"

    const val NOTE_MAX = 500

    /** 已留痕的"原判 …→ "前缀；重裁先剥掉再挂新的，链子不许越叠越长 */
    private val CHAIN = Regex("^(原判 [^→]+→ )+")

    private const val COLS = 8

    fun parse(text: String, path: String = PATH): List<LedgerRow> {
        val out = ArrayList<LedgerRow>()
        for ((i, raw) in text.split("\n").withIndex()) {
            // 只剥 CRLF：`trimEnd()` 会连尾部的制表符一起削掉，`labeled_at` 为空的合法占位行
            // 就会被读成"缺列"假坏行
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#") || line.startsWith("pool")) continue
            val c = line.split('\t')
            require(c.size >= COLS) {
                "$path 第 ${i + 1} 行缺列（台账一行 $COLS 列，实测 ${c.size} 列）：${c.joinToString("⇥")}"
            }
            require(VideoNormalizer.normTitle(c[2]).isNotEmpty()) {
                "$path 第 ${i + 1} 行题名归一后为空（verdict=${c[5]}）：[${c[2]}]"
            }
            val verdict = Verdict.fromWire(c[5])
            require(verdict != null) {
                "$path 第 ${i + 1} 行的裁决认不出来：[${c[5]}]，" +
                    "认得的只有 ${Verdict.values().joinToString("/") { it.wire }}"
            }
            out.add(LedgerRow(c[0], c[1], c[2], c[3], c[4], verdict, c[6], c[7], i + 1))
        }
        return out
    }

    /** 台账是制表符分隔的：裁决人复制粘贴进来的制表符/换行会把一行劈成两行 */
    fun squeeze(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    private fun clamp(value: String): String =
        if (value.length <= NOTE_MAX) value else value.substring(0, NOTE_MAX - 1) + "…"

    fun render(row: LedgerRow): String = listOf(
        row.pool, row.id, row.title, row.year, row.synmatch, row.verdict.wire, row.note, row.labeledAt
    ).joinToString("\t")

    fun intentOf(candidate: Candidate, verdict: Verdict, note: String, labeledAt: String): LedgerRow =
        LedgerRow(
            pool = POOL,
            id = candidate.row.id.substringAfter("asset:"),
            title = squeeze(candidate.row.title),
            year = squeeze(candidate.row.year ?: ""),
            synmatch = SYN_UNCHECKED,
            verdict = verdict,
            note = clamp(squeeze(note)),
            labeledAt = labeledAt,
            lineNo = 0
        )

    private fun stripChain(note: String): String = CHAIN.replace(note, "").trim()

    /** 一跳重裁的分隔符。整条形状：`原判 <wire> <ts> → 当初判由 · 重裁: 第一次 · 重裁: 第二次` */
    private const val HOP_SEP = " · 重裁: "

    /** 折叠痕迹：丢掉的必须是链子上最旧的几段（当初判由最旧），绝不许是最新那段 */
    private fun foldMarker(dropped: Int): String = if (dropped == 0) "" else " · 更早 $dropped 段留痕已折叠"

    private fun assemble(head: String, segments: List<String>, from: Int): String {
        val kept = segments.subList(from, segments.size).joinToString(HOP_SEP)
        // 当初判由被丢掉时，第一段保留的仍是「重裁」，所以分隔符要补在开头，不能让裸判由冒充当初判由
        val body = if (from == 0) kept else HOP_SEP + kept
        return head + body + foldMarker(from)
    }

    /**
     * 从最旧一段开始丢，一路丢到只剩最新一跳为止。
     * 上面 `CHAIN` 的注释早就写了「链子不许越叠越长」，但旧实现把这件事交给 `clamp` 从尾部截，
     * 切掉的正是最新一跳——那是本次改判的判由，也是 `ruledHintOf` 之外唯一的痕迹。
     * 只剩最新一跳仍超预算（裁决人自己写满 500 字判由）时，`clamp` 截的是这一跳**自己的尾部**：
     * 这是唯一能动到最新证据的入口，且 `原判 <wire> ` 标记始终保住。
     */
    private fun foldChain(head: String, segments: List<String>): String {
        var from = 0
        while (from < segments.size - 1 && assemble(head, segments, from).length > NOTE_MAX) from++
        return assemble(head, segments, from)
    }

    private fun reviseNote(old: LedgerRow, newNote: String): String = clamp(
        squeeze(
            foldChain(
                "原判 ${old.verdict.wire} ${old.labeledAt} → ",
                stripChain(old.note).split(HOP_SEP) + newNote
            )
        )
    )

    /** 追加到末尾，返回新文本与它的 1 基行号 */
    fun append(text: String, line: String): Pair<String, Int> {
        val base = if (text.isEmpty() || text.endsWith("\n")) text else text + "\n"
        return base + line + "\n" to base.count { it == '\n' } + 1
    }

    fun replaceLine(text: String, lineNo: Int, line: String): String {
        val lines = text.split("\n")
        require(lineNo in 1..lines.size && lines[lineNo - 1].isNotBlank()) {
            "台账里没有第 $lineNo 行，拒绝改写（多半是并行会话刚动过这份文件）"
        }
        val mutated = lines.toMutableList()
        mutated[lineNo - 1] = line
        return mutated.joinToString("\n")
    }

    /**
     * 一裁决一台账行（spec §9.2）：同键同裁决什么都不做；改判就地改写并留痕；
     * **同键两行一律拒绝**——台账是手维护文件，重复行意味着上一次写坏了，
     * 挑一条改会让另一条继续当依据，比不改更危险。
     */
    fun upsert(text: String, intent: LedgerRow): LedgerOutcome {
        val hits = parse(text).filter { it.key == intent.key }
        if (hits.size > 1) return LedgerOutcome.DuplicateRows(intent.key, hits.map { it.lineNo })
        if (hits.isEmpty()) {
            val (next, lineNo) = append(text, render(intent))
            return LedgerOutcome.Written(next, lineNo, appended = true)
        }
        val old = hits.first()
        if (old.verdict == intent.verdict) return LedgerOutcome.AlreadyRuled
        val rewritten = old.copy(
            verdict = intent.verdict,
            note = reviseNote(old, intent.note),
            labeledAt = intent.labeledAt
        )
        return LedgerOutcome.Written(replaceLine(text, old.lineNo, render(rewritten)), old.lineNo, false)
    }

    /** 进教材/进派生表的三种"不留"；keep 与 wrong-work 只留痕不进分母 */
    fun negativesOf(rows: List<LedgerRow>): List<TitleYearPair> =
        rows.filter { it.verdict.purge }
            .map { TitleYearPair(it.title, it.year.ifBlank { null }) }
}
