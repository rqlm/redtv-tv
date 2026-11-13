package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.redtv.tv.core.data.SynopsisPort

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
object SynopsisGate : SynopsisPort {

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

    /**
     * 空简介/占位简介闸门：用户原话"简介为空直接不要"。
     * 拦的是 `暂无简介`（火狐系列表接口的默认文案，实测库里 19 条活条目是它）和真正的空字段。
     *
     * 这条同时堵住了 v17 那三条假年重复行能进门的洞：三项两同要"标题同/年份同/简介同"里占两项，
     * 而重复行带着不同年份 + 空简介，实际只剩标题一项相符，判重自然形同虚设。
     * 和同名异物闸门一样**只作用在新建条目上**：命中库里已有条目时补线路不受影响。
     */
    override fun rejectsBlankSynopsis(desc: String?): Boolean {
        val norm = normalize(desc ?: "")
        return norm.isEmpty() || BLANK_SYNOPSIS.matches(norm)
    }

    /** 占位文案归一后只剩这几个字，中间最多夹一个修饰词；一句话简介（如"弘扬正气歌颂保家卫国的情怀"）不在这里 */
    private val BLANK_SYNOPSIS = Regex("(该片|这部剧|本剧|电视剧|影片)?(目前|暂时|暂)无(任何)?(剧情|简介|内容|资料|介绍|解说)?(简介)?")

    /** 采后复查页用：简介总表里有没有同名条目。只问有无，不做零重合判定，与闸门共用同一份懒加载索引 */
    override fun listed(context: Context, title: String): Boolean =
        reference(context).containsKey(normalize(title))

    /** 判定核心（与 Android 无关）：来件简介与片单同名片段一个字符二元组都不重合即同名异物 */
    // L4 阶段 D：app 单测（SynopsisGateTest）直接调用，跨模块后升 public
    fun rejects(titleKey: String, descNorm: String, refs: Map<String, String>): Boolean {
        if (descNorm.length < MIN_TEXT_LEN) return false
        val reference = refs[titleKey] ?: return false
        for (i in 0 until descNorm.length - 1) {
            if (reference.contains(descNorm.substring(i, i + 2))) return false
        }
        return true
    }

    /** 只留汉字/字母/数字并小写：标点、空格、括号在两边写法不同，留着只会制造假不重合 */
    override fun normalize(s: String): String =
        ZhConverterUtil.toSimple(s).filter { it.isLetterOrDigit() }.lowercase()

    /**
     * 简介回填用（用户裁夺"按总表回填这 20 条空简介"）：一次读表，只收 `titles` 点名的那些，
     * 返回**归一剧名 -> 总表原文**。要原文而不是归一化文本——归一化会把标点全抹掉，
     * 写进库里的简介是给老人看的。跑完即弃，不常驻内存。
     */
    override fun rawSynopses(context: Context, titles: Collection<String>): Map<String, String> {
        val wanted = titles.map { normalize(it) }.filter { it.isNotEmpty() }.toHashSet()
        if (wanted.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        runCatching {
            context.assets.open(ASSET).bufferedReader().use { reader ->
                reader.forEachLine { line -> collectRawSynopsis(line, wanted, out) }
            }
        }.onFailure { Log.e(TAG, "简介回填读取总表失败，本轮不回填: ${it.message}") }
        Log.i(TAG, "简介回填候选 ${titles.size} 部，总表命中 ${out.size} 部")
        return out
    }

    /** 同一剧名在总表里只可能有一条（预置表已按名去重），取第一条够，短于此长度的文案不配当简介 */
    // 同上，app 单测直接调用
    fun collectRawSynopsis(line: String, wanted: Set<String>, into: MutableMap<String, String>) {
        val tab = line.indexOf('\t')
        if (tab <= 0) return
        val key = normalize(line.substring(0, tab))
        if (key !in wanted || into.containsKey(key)) return
        val text = line.substring(tab + 1).trim()
        if (text.length >= MIN_TEXT_LEN) into[key] = text
    }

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
