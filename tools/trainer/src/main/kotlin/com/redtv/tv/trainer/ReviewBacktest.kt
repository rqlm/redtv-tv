package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.Verdict as RouterVerdict
import com.redtv.tv.trainer.ReviewPage.esc

/** 开窗快照上的实际路由读数。只供桌面结果页展示，不参与四门、历史行或排队。 */
internal class ReviewBacktest(
    private val scoring: Mod1Scoring,
    private val rows: List<Row>,
    private val batchSize: Int
) {
    data class Row(
        val candidate: Candidate,
        val verdict: RouterVerdict,
        val opening: Boolean,
        val inBatch: Boolean,
        val manual: Boolean
    ) {
        val channel: String get() = when (verdict.source) {
            FilterRouter.MODEL_SOURCE -> "ONNX 简介"
            "synopsis" -> "旧词表简介"
            "title", "title_fallback" -> "旧词表题名"
            else -> "未打分"
        }
        val source: String get() = candidate.row.sourceName.ifBlank { "来源未知" }
        val scope: String get() = when {
            inBatch -> "本轮"
            candidate.ruled != null -> "历史"
            else -> "未裁"
        }

        val priority: Boolean get() = verdict.fit >= FilterRouter.FIT_LINE &&
            (candidate.ruled == Verdict.NOTRED || (candidate.ruled == null && candidate.evidence.gap))
        val pending: Boolean get() = verdict.state == FilterRouter.STATE_DOUBT
        val needsReview: Boolean get() = ReviewQueue.admitted(candidate)
    }

    private fun errors(group: List<Row>, label: Verdict, state: Int): String {
        // 未打分也会给 STATE_FIT 以保持可见性，不能拿它充当模型预测。
        val labeled = group.filter { it.verdict.source.isNotEmpty() && it.candidate.ruled == label }
        return if (labeled.isEmpty()) "—" else "${labeled.count { it.verdict.state == state }}/${labeled.size}"
    }

    fun html(): String = buildString {
        val covered = rows.count { it.manual }
        append("<div class=\"card backtest\"><h3>本次会话实际打分 · 随包主模型与回退通道</h3>")
        append("<p>").append(if (scoring.modelPresent) "ONNX 已加载" else "ONNX 未加载，回退旧词表")
        append(" · model_int8.onnx MD5 <code>").append(esc(scoring.onnxMd5 ?: "不可用"))
        append("</code> · vocab.txt MD5 <code>").append(esc(scoring.vocabMd5 ?: "不可用")).append("</code></p>")
        append("<p>开窗时的 filter_model.txt 版本 ").append(esc(scoring.legacyVersion ?: "未知"))
        append(" · MD5 <code>").append(esc(scoring.legacyMd5 ?: "不可用")).append("</code></p>")
        append("<p>本轮人工裁决 $batchSize 部，按题名与年份去重，改判只记最终一次。")
        append("下表活条目覆盖 $covered 部，未覆盖 ${batchSize - covered} 部。没有同批对照，不估算节省比例。</p>")
        append("<p>开窗快照共 ${rows.size} 条活条目，模型待确认 ${rows.count { it.pending }} 条，")
        append("开局需复核 ${rows.count { it.opening }} 条，当前需复核 ${rows.count { it.needsReview }} 条。")
        append("同题同年逐行统计，人工量只计最后裁决的卡片。历史仅含本轮未处理的已裁条目。</p>")
        append("<p>ONNX 符合度 ≤ ${FilterRouter.REJECT_LINE} 判退，≥ ${FilterRouter.FIT_LINE} 放行，中间为待确认。")
        append("旧词表回退只放行。误放、误杀分别对照已打分的 notred、keep，分母为空显示 —。</p>")
        append("<p>按开局和当前台账分别统计未裁的活条目。符合度 ≤ ${ReviewQueue.LINE}、未打分或有证据缺口均需复核，")
        append("手动拉回和跳过不改变这项统计。</p>")
        append("<table><thead><tr><th>通道</th><th>来源</th><th>裁决</th><th>条目</th><th>误放 / notred</th>")
        append("<th>误杀 / keep</th><th>模型待确认</th><th>开局需复核</th><th>当前需复核</th><th>本轮人工（部）</th></tr></thead><tbody>")
        val groups = rows.groupBy { Triple(it.channel, it.source, it.scope) }
        for ((key, group) in groups) {
            val (channel, source, scope) = key
            append("<tr><td>${esc(channel)}</td><td>${esc(source)}</td><td>${esc(scope)}</td><td>${group.size}</td>")
            append("<td>${errors(group, Verdict.NOTRED, FilterRouter.STATE_FIT)}</td>")
            append("<td>${errors(group, Verdict.KEEP, FilterRouter.STATE_REJECT)}</td>")
            append("<td>${group.count { it.pending }}</td>")
            append("<td>${group.count { it.opening }}</td><td>${group.count { it.needsReview }}</td>")
            append("<td>${group.count { it.manual }}</td></tr>")
        }
        append("</tbody></table>")
        val priority = rows.filter { it.priority }.sortedByDescending { it.verdict.fit }
        if (priority.isNotEmpty()) {
            append("<details><summary>高分冲突优先核查（${priority.size} 条，仅提示，队列不变）</summary><ul>")
            for (r in priority) {
                val c = r.candidate
                append("<li>${esc(c.row.title)}（${esc(c.row.year ?: "年份缺失")}） · ${esc(r.source)} · ")
                append("${ReviewIo.formatScore(c.score)} · ${r.scope} · ")
                append(if (c.ruled == Verdict.NOTRED) "notred" else "证据缺口").append("</li>")
            }
            append("</ul></details>")
        }
        append("</div>")
    }
}
