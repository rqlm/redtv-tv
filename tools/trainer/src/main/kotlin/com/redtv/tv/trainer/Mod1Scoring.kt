package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.spider.Mod1Model
import com.redtv.tv.core.common.Mod1Scorer
import java.io.File

/**
 * 复核工具的打分口：与盒子上的 [FilterRouter.judge] 同源，不重算任何东西。
 * `score` 一律是**符合度**（越大越像红色题材），与旧版"非红置信度"方向相反。
 */
class Mod1Scoring(private val scorer: Mod1Scorer?, private val legacy: FilterModel) {

    /**
     * 随包 ONNX 是否真的在场（[load] 读不到资产、或 [Mod1Scorer] 建不起来就是 false）。
     *
     * 存在的唯一理由：出表方（`ScoreLibrary`）的「- 模型：」身份行必须按**实际在打分的对象**生成，
     * 不能再拿旧 n-gram 的指纹冒充打分模型（B12-fix1 / I-1）。这里只报有无，不暴露 scorer 本体。
     */
    val modelPresent: Boolean get() = scorer != null

    fun judge(title: String, description: String) =
        FilterRouter.judge(title, description, scorer, legacy)

    fun score(title: String, description: String): Double = judge(title, description).fit

    companion object {
        /** 随包打分资产（相对仓库根）：`ScoreLibrary` 算身份行 md5 用同一份路径，别两处写死 */
        const val PATH_ONNX = "app/src/main/assets/mod1/model_int8.onnx"
        const val PATH_VOCAB = "app/src/main/assets/mod1/vocab.txt"

        /**
         * 从仓库根加载随包资产。模型读不到时 [scorer] 为 null，全部退回旧题名通道——
         * 与盒子上的退化路径完全一样，不给工具单独开一条"更聪明"的路。
         */
        fun load(root: File): Mod1Scoring {
            val legacy = runCatching {
                FilterModel.parse(File(root, "app/src/main/assets/filter_model.txt").readText(Charsets.UTF_8))
            }.getOrDefault(FilterModel.EMPTY)
            val vocabFile = File(root, PATH_VOCAB)
            val modelFile = File(root, PATH_ONNX)
            val scorer = runCatching {
                if (!vocabFile.isFile || !modelFile.isFile) return@runCatching null
                Mod1Model(vocabFile.readLines(Charsets.UTF_8), modelFile.readBytes())
            }.getOrNull()
            return Mod1Scoring(scorer, legacy)
        }
    }
}
