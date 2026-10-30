package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.FilterRouter
import com.redtv.tv.core.spider.Mod1Model
import com.redtv.tv.core.spider.Mod1Scorer
import java.io.File

/**
 * 复核工具的打分口：与盒子上的 [FilterRouter.judge] 同源，不重算任何东西。
 * `score` 一律是**符合度**（越大越像红色题材），与旧版"非红置信度"方向相反。
 */
class Mod1Scoring(private val scorer: Mod1Scorer?, private val legacy: FilterModel) {

    fun judge(title: String, description: String) =
        FilterRouter.judge(title, description, scorer, legacy)

    fun score(title: String, description: String): Double = judge(title, description).fit

    companion object {
        /**
         * 从仓库根加载随包资产。模型读不到时 [scorer] 为 null，全部退回旧题名通道——
         * 与盒子上的退化路径完全一样，不给工具单独开一条"更聪明"的路。
         */
        fun load(root: File): Mod1Scoring {
            val legacy = runCatching {
                FilterModel.parse(File(root, "app/src/main/assets/filter_model.txt").readText(Charsets.UTF_8))
            }.getOrDefault(FilterModel.EMPTY)
            val vocabFile = File(root, "app/src/main/assets/mod1/vocab.txt")
            val modelFile = File(root, "app/src/main/assets/mod1/model_int8.onnx")
            val scorer = runCatching {
                if (!vocabFile.isFile || !modelFile.isFile) return@runCatching null
                Mod1Model(vocabFile.readLines(Charsets.UTF_8), modelFile.readBytes())
            }.getOrNull()
            return Mod1Scoring(scorer, legacy)
        }
    }
}
