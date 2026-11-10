package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel

/**
 * 吸收门（spec §8）：重训之后，本批"不留"里还有没有模型压根没学的。
 *
 * 四分法各有出口——`unabsorbed`（有片段但分数还在 0.5 及以下）= 本轮没做完，闸门必须红；
 * `unlearnable`（模型这一路凑不出任何片段）= 模型永远管不了，只能靠规则闸门，不算失败；
 * `ruleOnly`（形态退）= 刻意不进模型分母，进教材反而会把形态判据学成题名判据；
 * `excludedFromModel`（层② 红而不要）= Task 6 起就不进教材（`TrainingCorpus` 的 `excludedNeg2`），
 * 模型永远学不会它 ⇒ 既不算失败，也不进分母，只给人看一眼名单。
 */
object ReviewAbsorption {

    data class Result(
        val passed: Boolean,
        val unabsorbed: List<Pair<String, Double>>,
        val unlearnable: List<String>,
        val ruleOnly: List<String>,
        /** 层②（红而用户不收）不进教材，模型永远学不会 → 不算失败，也不进分母 */
        val excludedFromModel: List<String>
    )

    fun gate(model: FilterModel, batch: List<VerdictRow>): Result {
        val unabsorbed = ArrayList<Pair<String, Double>>()
        val unlearnable = ArrayList<String>()
        val ruleOnly = ArrayList<String>()
        val excluded = ArrayList<String>()
        for (r in batch) {
            when (r.verdict) {
                Verdict.FORM_REJECT -> ruleOnly.add(r.title)
                Verdict.RED_REJECT -> excluded.add(r.title)
                Verdict.NOTRED -> {
                    val input = FilterInput(r.title, r.synopsis)
                    // 片段判据跟着模型的通道路由走：题名凑不出片、简介凑得出片的，
                    // 模型是学得会的，不该再被算进「零片段学不到」那一桶
                    if (model.evidenceOf(input).isEmpty()) unlearnable.add(r.title)
                    else {
                        val s = model.score(input)
                        if (s <= 0.5) unabsorbed.add(r.title to s)
                    }
                }
                Verdict.KEEP, Verdict.WRONG_WORK -> Unit
            }
        }
        return Result(unabsorbed.isEmpty(), unabsorbed, unlearnable, ruleOnly, excluded)
    }
}
