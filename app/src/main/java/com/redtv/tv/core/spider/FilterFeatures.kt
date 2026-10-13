package com.redtv.tv.core.spider

/**
 * 模型特征域：**归一化标题**的 2/3/4 字连续片段，同一片段重复出现只计一次。
 *
 * 这份文件必须保持纯 Kotlin（一个 Android import 都不许有）：`:tools:trainer` 直接编这同一份，
 * 否则就会出现"电脑按一种特征训练、盒子按另一种特征打分"的静默漂移。
 */
object FilterFeatures {

    private val SIZES = intArrayOf(2, 3, 4)

    fun of(normTitle: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in SIZES) {
            if (normTitle.length < n) continue
            for (i in 0..normTitle.length - n) out.add(normTitle.substring(i, i + n))
        }
        return out
    }
}
