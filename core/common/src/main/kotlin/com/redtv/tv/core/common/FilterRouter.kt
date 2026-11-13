package com.redtv.tv.core.common

/**
 * 一次入库判定：三态（写库）、status（可见性）、符合度（页面）、以及旧通道的解释性证据。
 *
 * `source` 取值：`mod1`＝新模型；`synopsis`/`title_fallback`/`title`＝旧 n-gram 的三种来路；
 * 空串＝模型没装/读坏（旧通道 UNSCORED），或模型给了不可信的分数（NaN/∞/越界）。
 * 注意「权重非空但一个特征都没命中」不算空串：旧通道照样给出 `score = 0.5`，
 * `source` 按来路写 `synopsis`/`title_fallback`/`title`。
 */
data class Verdict(
    val state: Int,
    val status: Int,
    val fit: Double,
    val reason: String,
    val channel: FilterChannel,
    val source: String
)

/**
 * 路由与三态的唯一实现（spec §3.1/§3.2）。
 *
 * 规则只有一句：**简介有效字数 ≥30 且新模型就位**才走 ONNX，否则退回旧 n-gram 通道
 * （简介优先、题名兜底；旧通道在模型带 `d:` 权重且简介 ≥30 字时会给出 `channel = SYNOPSIS`）。
 * 旧通道永不拦停——`FilterModel.blockThreshold` 恒 1.01，这是"零误杀"那半边保险丝。
 */
object FilterRouter {

    const val STATE_REJECT = 0
    const val STATE_FIT = 1
    const val STATE_DOUBT = 2

    /** 写死，不参与训练搜索（spec §4.4） */
    const val FIT_LINE = 0.85
    const val REJECT_LINE = 0.25

    const val MODEL_SOURCE = "mod1"

    fun judge(title: String, synopsis: String, mod1: Mod1Scorer?, legacy: FilterModel): Verdict {
        val cleaned = Mod1Text.clean(synopsis)
        if (mod1 != null && cleaned.effectiveChars >= FilterFeatures.DESC_MIN_CHARS) {
            // null＝模型没装或首次推理已炸：这一次退回旧通道（spec §3.3-1/2）
            val fit = mod1.fit(cleaned.text) ?: return legacyVerdict(title, synopsis, legacy)
            // 给了数但不可信（NaN/∞/越界）：按未打分处理（spec §3.3-3），**不回退旧通道**——
            // 回退等于替模型编一个它没给出的答案，旧通道还会给这条算出个像样的分
            if (!fit.isFinite() || fit !in 0.0..1.0) {
                return Verdict(STATE_FIT, 1, FilterModel.UNSCORED, "", FilterChannel.SYNOPSIS, "")
            }
            val state = when {
                fit >= FIT_LINE -> STATE_FIT
                fit <= REJECT_LINE -> STATE_REJECT
                else -> STATE_DOUBT
            }
            return Verdict(
                state = state,
                status = if (state == STATE_REJECT) 0 else 1,
                fit = fit,
                reason = "",
                channel = FilterChannel.SYNOPSIS,
                source = MODEL_SOURCE
            )
        }
        return legacyVerdict(title, synopsis, legacy)
    }

    /**
     * 旧 n-gram 兜底：分与通道仍按 `FilterModel.suspectOf` 算，**但永不拦停**。
     * `fit = 1 - 非红置信度` 只为让页面用同一个「符合度」刻度说话（复查页角标再按 100 - pct 还原）。
     */
    private fun legacyVerdict(title: String, synopsis: String, model: FilterModel): Verdict {
        val s = model.suspectOf(FilterInput(title, synopsis))
        if (s.score < 0.0) {
            return Verdict(STATE_FIT, 1, FilterModel.UNSCORED, "", s.channel, "")
        }
        val source = when {
            s.channel == FilterChannel.SYNOPSIS -> "synopsis"
            model.hasDescChannel -> "title_fallback"
            else -> "title"
        }
        return Verdict(STATE_FIT, 1, 1.0 - s.score, s.reason, s.channel, source)
    }
}
