package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log

/**
 * 随包模型的唯一读取口：读一次常驻内存，读不到/读坏就当没装（[FilterModel.EMPTY]），
 * 于是复查页退化成今天的样子。形状照 [SynopsisGate]——同样只读 assets、同样"读不到就退回旧行为"。
 *
 * **`:tools:trainer` 白名单四件（`VideoNormalizer`/`FilterFeatures`/`FilterModel`/trainer 整包）里，
 * 模型这条线上只有它 import Android**：include 列表没有它，谁把它加进去，JVM 编译当场炸——这是故意的，不是缺配置。
 * （本句只约束白名单那几件；`core/spider/` 另有七件与模型无关的文件也 import Android，不在其列。）
 */
object FilterModelSource {

    private const val TAG = "FilterModelSource"

    @Volatile
    private var cached: FilterModel? = null

    /** 复查页进页调一次、采集入库口逐条目调；首次触发读 asset，之后是一次易失读 */
    fun model(context: Context): FilterModel =
        cached ?: synchronized(this) { cached ?: load(context).also { cached = it } }

    internal fun load(context: Context): FilterModel =
        runCatching {
            val text = context.assets.open(FilterModel.ASSET).bufferedReader().use { it.readText() }
            FilterModel.parse(text).also(::report)
        }.onFailure { Log.e(TAG, "过滤模型读不到或读坏了，按未安装处理（复查页排序退化为今天）", it) }
            .getOrDefault(FilterModel.EMPTY)

    /**
     * 日志口径：**「就位」只留给真的长出了权重的模型**。
     * 空权重文件是合法形状（`parse` 会丢光非正权重），但它一条也不会拦、`suspectOf` 恒为
     * [FilterModel.UNSCORED]，线上行为跟没装一样——那时喊 info「就位」就是在骗查日志的人。
     */
    private fun report(model: FilterModel) {
        if (model.weights.isEmpty()) {
            Log.w(TAG, "过滤模型是空的（权重段 0 条）：不拦停也不排序，复查页等于没装")
        } else {
            val t = model.weights.keys.count { it.startsWith(FilterFeatures.TITLE_PREFIX) }
            val d = model.weights.keys.count { it.startsWith(FilterFeatures.DESC_PREFIX) }
            Log.i(
                TAG,
                "过滤模型就位：特征 ${model.weights.size} 条（t:$t / d:$d），" +
                    "简介通道 ${if (model.hasDescChannel) "开" else "关（旧模型，全走题名）"}，" +
                    "阈值 ${model.blockThreshold}"
            )
        }
    }
}
