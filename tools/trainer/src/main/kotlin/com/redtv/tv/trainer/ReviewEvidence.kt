package com.redtv.tv.trainer

import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.redtv.tv.core.spider.VideoNormalizer
import java.io.File

/**
 * 两份外部证据 + 一条形态线索（spec §7.2）。三份资产都在 assets 里，电脑侧读盘、不联网。
 *
 * `normalize` 是 app 侧 `SynopsisGate.normalize` 的**副本**（那边 import 了 Android Context，
 * trainer 白名单编不进来），两边必须逐字相同——由 `EvidenceIndexTest` 的源码守卫钉住。
 * 漂了就会出现"电脑按一种键查证据、盒子按另一种键"，两份索引静默错开。
 */
class EvidenceIndex(
    private val doulistYears: Map<String, Set<String>>,
    private val synopsisKeys: Set<String>
) {

    fun doubanListed(title: String, year: String?): Boolean {
        val key = normalize(title)
        if (key.isEmpty()) return false
        val years = doulistYears[key] ?: return false
        val cleaned = if (year == null) null else VideoNormalizer.cleanYear(year)
        if (cleaned == null) return true
        return cleaned in years || ANY_YEAR in years
    }

    fun synopsisListed(title: String): Boolean {
        val key = normalize(title)
        return key.isNotEmpty() && key in synopsisKeys
    }

    fun evidenceOf(title: String, year: String?): Evidence = Evidence(
        doubanListed = doubanListed(title, year),
        synopsisListed = synopsisListed(title),
        longTitle = VideoNormalizer.isLongTitle(title)
    )

    /** 单测用它核对片单规模，别把"读到 0 个片名"当成正常 */
    fun doulistTitles(): Int = doulistYears.size

    companion object {

        /** 片单里年份缺失时的哨兵：让"同名但片单没记年份"仍算命中 */
        private const val ANY_YEAR = ""
        private const val MIN_TEXT_LEN = 20

        private val DOULIST_ASSETS = listOf(
            "douban_doulist_2800791.csv",
            "douban_doulist_108592425.csv"
        )
        private const val SYNOPSIS_ASSET = "douban_synopsis.tsv"

        /** 只留汉字/字母/数字并小写：标点、空格、括号在两边写法不同，留着只会制造假不重合 */
        internal fun normalize(s: String): String =
            ZhConverterUtil.toSimple(s).filter { it.isLetterOrDigit() }.lowercase()

        /** 极简 CSV 行解析：支持双引号包裹与 "" 转义（与 app 侧 `DoubanDoulist.parseRow` 同一口径） */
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

        fun load(assetsDir: File): EvidenceIndex {
            for (name in DOULIST_ASSETS + SYNOPSIS_ASSET) {
                require(File(assetsDir, name).isFile) {
                    "缺证据资产 $name（在 $assetsDir 下）：宁可退出，也不要把「读不到」当成「没有证据」"
                }
            }
            val doulist = HashMap<String, MutableSet<String>>()
            for (name in DOULIST_ASSETS) {
                File(assetsDir, name).readLines(Charsets.UTF_8).drop(1).forEach { line ->
                    val cols = parseRow(line)
                    if (cols.size < 2 || cols[0].isBlank()) return@forEach
                    val key = normalize(cols[0])
                    if (key.isEmpty()) return@forEach
                    doulist.getOrPut(key) { mutableSetOf() } +=
                        VideoNormalizer.cleanYear(cols[1]) ?: ANY_YEAR
                }
            }
            val synopsis = HashSet<String>()
            File(assetsDir, SYNOPSIS_ASSET).forEachLine(Charsets.UTF_8) { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) return@forEachLine
                val key = normalize(line.substring(0, tab))
                if (key.isEmpty()) return@forEachLine
                val text = normalize(line.substring(tab + 1))
                if (text.length >= MIN_TEXT_LEN) synopsis.add(key)
            }
            return EvidenceIndex(doulist, synopsis)
        }
    }
}
