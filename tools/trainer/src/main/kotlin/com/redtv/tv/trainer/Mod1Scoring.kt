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
class Mod1Scoring(
    private val scorer: Mod1Scorer?,
    private val legacy: FilterModel,
    val onnxMd5: String? = null,
    val vocabMd5: String? = null,
    val legacyMd5: String? = null
) {

    /**
     * 随包 ONNX 是否真的在场（[load] 读不到资产、或 [Mod1Scorer] 建不起来就是 false）。
     *
     * 只代表载入成功。逐行实际使用哪一路须看 [judge] 返回的 source，推理失败仍可能回退。
     */
    val modelPresent: Boolean get() = scorer != null
    val legacyVersion: String? get() = legacy.meta["model_version"]

    fun judge(title: String, description: String) =
        FilterRouter.judge(title, description, scorer, legacy)

    fun score(title: String, description: String): Double = judge(title, description).fit

    companion object {
        /** 随包打分资产（相对仓库根）：`ScoreLibrary` 算身份行 md5 用同一份路径，别两处写死 */
        const val PATH_ONNX = "app/src/main/assets/mod1/model_int8.onnx"
        const val PATH_VOCAB = "app/src/main/assets/mod1/vocab.txt"

        /**
         * 用同一份字节载入和标识模型。桌面回测时磁盘上的旧词表可能已被重训替换。
         * ONNX 读不到时 [scorer] 为 null，由路由器回退旧词表（简介或题名）。
         */
        fun load(root: File): Mod1Scoring {
            fun bytes(path: String) = runCatching { File(root, path).readBytes() }.getOrNull()
            val legacyBytes = bytes(PATH_MODEL)
            val legacy = legacyBytes?.let { runCatching { FilterModel.parse(it.toString(Charsets.UTF_8)) }.getOrNull() }
                ?: FilterModel.EMPTY
            val vocab = bytes(PATH_VOCAB)
            val model = bytes(PATH_ONNX)
            val scorer = runCatching {
                if (vocab == null || model == null) return@runCatching null
                Mod1Model(vocab.inputStream().bufferedReader(Charsets.UTF_8).readLines(), model)
            }.getOrNull()
            return Mod1Scoring(scorer, legacy, model?.let(::md5), vocab?.let(::md5), legacyBytes?.let(::md5))
        }
    }
}
