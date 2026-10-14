package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log

/**
 * 随包模型的唯一读取口：读一次常驻内存，读不到/读坏就当没装（[FilterModel.EMPTY]），
 * 于是复查页退化成今天的样子。形状照 [SynopsisGate]——同样只读 assets、同样"读不到就退回旧行为"。
 *
 * **只有这个文件 import Android**：`:tools:trainer` 的 sourceSet 里没有它，谁把它加进 T3 的
 * include 列表，JVM 编译当场炸——这是故意的，不是缺配置。
 */
object FilterModelSource {

    private const val TAG = "FilterModelSource"

    @Volatile
    private var cached: FilterModel? = null

    /** 复查页每次进页调一次；首次触发读 asset */
    fun model(context: Context): FilterModel =
        cached ?: synchronized(this) { cached ?: load(context).also { cached = it } }

    private fun load(context: Context): FilterModel =
        runCatching {
            val text = context.assets.open(FilterModel.ASSET).bufferedReader().use { it.readText() }
            FilterModel.parse(text).also {
                Log.i(TAG, "过滤模型就位：特征 ${it.weights.size} 条，阈值 ${it.blockThreshold}")
            }
        }.onFailure { Log.e(TAG, "过滤模型读不到或读坏了，按未安装处理（复查页排序退化为今天）", it) }
            .getOrDefault(FilterModel.EMPTY)
}
