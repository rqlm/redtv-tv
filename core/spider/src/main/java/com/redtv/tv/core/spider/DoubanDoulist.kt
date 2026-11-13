package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import com.redtv.tv.core.common.VideoNormalizer
import com.redtv.tv.core.data.DoubanListPort

/**
 * 豆瓣双片单索引（片名 → 片单里出现过的年份集合）。
 *
 * 采集链路不看这里——它靠分类器 + 简介闸门。只有**采后复查页**要问"这条有没有片单证据"，
 * 所以做成按需懒加载的只读索引。
 *
 * 口径提醒（红线底线）：**在片单 ≠ 保留理由**，最终判据是简介。所以页面把"片单命中"和
 * "简介总表有同名条目"分成两条证据列，绝不合成一条"有证据"。
 */
object DoubanDoulist : DoubanListPort {

    private const val TAG = "DoubanDoulist"
    private val ASSETS = listOf(
        "douban_doulist_2800791.csv",
        "douban_doulist_108592425.csv"
    )

    /** 片单里年份缺失时存的哨兵：它让"同名但片单没记年份"仍能算命中 */
    private const val ANY_YEAR = ""

    @Volatile
    private var index: Map<String, Set<String>>? = null

    /** 仅复查页（已在 IO 线程）调用；首次触发读两份 asset 建索引 */
    override fun listed(context: Context, title: String, year: String?): Boolean =
        matches(SynopsisGate.normalize(title), VideoNormalizer.cleanYear(year ?: ""), reference(context))

    /** 判定核心（与 Android 无关）：同名是前提，两边都记了年份时年份必须相同 */
    internal fun matches(titleKey: String, year: String?, byTitle: Map<String, Set<String>>): Boolean {
        val years = byTitle[titleKey] ?: return false
        if (year == null) return true
        return years.contains(year) || years.contains(ANY_YEAR)
    }

    internal fun merge(index: MutableMap<String, MutableSet<String>>, line: String) {
        val cols = parseRow(line)
        if (cols.size < 2 || cols[0].isBlank()) return
        val key = SynopsisGate.normalize(cols[0])
        if (key.isEmpty()) return
        index.getOrPut(key) { mutableSetOf() } += VideoNormalizer.cleanYear(cols[1]) ?: ANY_YEAR
    }

    /** 极简 CSV 行解析：支持双引号包裹与 "" 转义（回填链路原来那份挪到这里共用） */
    internal fun parseRow(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> { out.add(sb.toString().trim()); sb.setLength(0) }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString().trim())
        return out
    }

    private fun reference(context: Context): Map<String, Set<String>> =
        index ?: synchronized(this) {
            index ?: load(context).also { index = it }
        }

    private fun load(context: Context): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        for (asset in ASSETS) {
            try {
                context.assets.open(asset).bufferedReader().use { reader ->
                    reader.lineSequence().drop(1).forEach { line -> merge(out, line) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "读取片单资产失败($asset): ${e.message}")
            }
        }
        Log.i(TAG, "豆瓣片单索引就绪：${out.size} 个片名")
        return out
    }
}
