package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import com.github.houbb.opencc4j.util.ZhConverterUtil

/**
 * 同名异物闸门：新建条目前，拿来件简介与豆瓣片单同名条目的简介做字符二元组比对，
 * 一个二元组都不重合即判定为"同名不同剧"，拒收。
 *
 * 拦的是《灵与肉》(1992 台湾情色片冒充 1982 剧版)、《猎人》(威廉达福片冒充抗日剧)、
 * 《穿越烽火线》(2030 科幻片冒充抗战剧) 这一类归一化剧名完全相同、黑名单和分类器都挡不住的条目。
 *
 * 库内 950 部活条目回测：误拒 0 部，同时命中 14 部已清退的同名异物。
 * 只对"片单里有同名条目"的来件生效——片单外一律放行给分类器判断，白名单闸门是用户明确否决过的方向。
 */
object SynopsisGate {

    private const val TAG = "SynopsisGate"
    private const val ASSET = "douban_synopsis.tsv"

    /** 双方各自短于此长度就不作比对：源站"暂无简介"占位文案、豆瓣一句话简介都不构成证据 */
    private const val MIN_TEXT_LEN = 20

    @Volatile
    private var refs: Map<String, String>? = null

    /** 仅采集链路（已在 IO 线程）调用；首次触发会读 asset 建索引 */
    fun rejects(context: Context, title: String, desc: String?): Boolean {
        val descNorm = normalize(desc ?: "")
        if (descNorm.length < MIN_TEXT_LEN) return false
        return rejects(normalize(title), descNorm, reference(context))
    }

    /** 采后复查页用：简介总表里有没有同名条目。只问有无，不做零重合判定，与闸门共用同一份懒加载索引 */
    fun listed(context: Context, title: String): Boolean =
        reference(context).containsKey(normalize(title))

    /** 判定核心（与 Android 无关）：来件简介与片单同名片段一个字符二元组都不重合即同名异物 */
    internal fun rejects(titleKey: String, descNorm: String, refs: Map<String, String>): Boolean {
        if (descNorm.length < MIN_TEXT_LEN) return false
        val reference = refs[titleKey] ?: return false
        for (i in 0 until descNorm.length - 1) {
            if (reference.contains(descNorm.substring(i, i + 2))) return false
        }
        return true
    }

    /** 只留汉字/字母/数字并小写：标点、空格、括号在两边写法不同，留着只会制造假不重合 */
    internal fun normalize(s: String): String =
        ZhConverterUtil.toSimple(s).filter { it.isLetterOrDigit() }.lowercase()

    private fun reference(context: Context): Map<String, String> =
        refs ?: synchronized(this) {
            refs ?: load(context).also { refs = it }
        }

    /** 存归一化后的简介原文而不是二元组集合：1140 部约 0.7MB，集合形态要吃十几 MB 堆 */
    private fun load(context: Context): Map<String, String> {
        val map = HashMap<String, String>()
        runCatching {
            context.assets.open(ASSET).bufferedReader().use { reader ->
                reader.forEachLine { line ->
                    val tab = line.indexOf('\t')
                    if (tab <= 0) return@forEachLine
                    val key = normalize(line.substring(0, tab))
                    val text = normalize(line.substring(tab + 1))
                    if (key.isNotEmpty() && text.length >= MIN_TEXT_LEN) map[key] = text
                }
            }
        }.onFailure { Log.e(TAG, "同名异物参考库读取失败，本轮闸门失效: ${it.message}") }
        Log.i(TAG, "同名异物参考库就绪：${map.size} 部")
        return map
    }
}
