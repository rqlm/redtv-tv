package com.redtv.tv.core.spider

/**
 * 新模型的文本入口：384 字截断、不剥片名。
 *
 * 训练侧用的就是 `clean("", raw, 384, stripTitle=False)`（计划 A 的 `common.clean`），
 * 这里一个字都不许多做——两边清洗口径一旦分叉，盒子上的分数就和训练时的分数不是一回事。
 */
object Mod1Text {

    const val MAX_CHARS = 384

    fun clean(rawDescription: String): FilterFeatures.Cleaned =
        FilterFeatures.clean("", rawDescription, MAX_CHARS, stripTitle = false)
}
