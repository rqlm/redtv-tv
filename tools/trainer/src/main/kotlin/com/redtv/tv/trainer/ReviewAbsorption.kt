package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.VideoNormalizer

/**
 * 吸收门（spec §8）：重训之后，本批"不留"里还有没有模型压根没学的。
 *
 * 三分法各有出口——`unabsorbed`（有片段但分数还在 0.5 及以下）= 本轮没做完，闸门必须红；
 * `unlearnable`（归一后凑不出 2 字片段）= 模型永远管不了，只能靠规则闸门，不算失败；
 * `ruleOnly`（形态退）= 刻意不进模型分母，进教材反而会把形态判据学成题名判据。
 */
object ReviewAbsorption {

    data class Result(
        val passed: Boolean,
        val unabsorbed: List<Pair<String, Double>>,
        val unlearnable: List<String>,
        val ruleOnly: List<String>
    )

    fun gate(model: FilterModel, batch: List<VerdictRow>): Result {
        val unabsorbed = ArrayList<Pair<String, Double>>()
        val unlearnable = ArrayList<String>()
        val ruleOnly = ArrayList<String>()
        for (r in batch) {
            when (r.verdict) {
                Verdict.FORM_REJECT -> ruleOnly.add(r.title)
                Verdict.NOTRED, Verdict.RED_REJECT -> {
                    if (FilterFeatures.of(VideoNormalizer.normTitle(r.title)).isEmpty()) {
                        unlearnable.add(r.title)
                    } else {
                        val s = model.score(FilterInput(r.title))
                        if (s <= 0.5) unabsorbed.add(r.title to s)
                    }
                }
                Verdict.KEEP, Verdict.WRONG_WORK -> Unit
            }
        }
        return Result(unabsorbed.isEmpty(), unabsorbed, unlearnable, ruleOnly)
    }
}
