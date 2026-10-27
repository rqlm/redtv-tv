package com.redtv.tv.trainer

import com.redtv.tv.core.spider.VideoNormalizer

/**
 * 派生表 `app/src/main/assets/review_purges.tsv`（spec §7.1/§10.2）。
 *
 * 它是台账的**投影**，只由 `derive` 整体重写，手改没有意义（下一次 review 就被覆盖）。
 * 不带版本号也不带时间戳：内容相同的两版必须逐字节相同，否则开机迁移的 sha256 会白重放一次。
 */
object ReviewPurgeTable {

    const val PATH = "app/src/main/assets/review_purges.tsv"
    const val HEADER = "# title\tyear"

    fun derive(negatives: List<TitleYearPair>): String {
        val folded = LinkedHashMap<String, TitleYearPair>()
        for (p in negatives) {
            for (v in listOf(p.title, p.year ?: "")) {
                require(!v.contains('\t') && !v.contains('\n') && !v.contains('\r')) {
                    "题名或年份里带了制表符/换行，会写坏派生表：[${p.title}]"
                }
            }
            folded.putIfAbsent(mergeKey(p.title, p.year), p)
        }
        val body = folded.toList().sortedBy { it.first }.joinToString("\n") { (_, p) ->
            "${ReviewLedger.squeeze(p.title)}\t${p.year ?: ""}"
        }
        return if (body.isEmpty()) "$HEADER\n" else "$HEADER\n$body\n"
    }

    /** 严格解析：坏行带行号当场抛。宁可整张表不应用，也不能把"半张表"当成一整张 */
    fun parse(text: String, path: String): List<TitleYearPair> {
        val out = ArrayList<TitleYearPair>()
        val seen = HashSet<String>()
        for ((i, raw) in text.split("\n").withIndex()) {
            // 只剥 CRLF 的尾巴：`trimEnd()` 会把"题名⇥（空年份）"这一行的制表符也削掉，
            // 空年份是有效占位列，被削掉就成了"缺一列"的假坏行
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.split('\t')
            require(c.size == 2) {
                "$path 第 ${i + 1} 行应该是「题名⇥年份」两列，实测 ${c.size} 列：[${line}]"
            }
            val title = c[0].trim()
            require(VideoNormalizer.normTitle(title).isNotEmpty()) {
                "$path 第 ${i + 1} 行题名归一后为空，这一行清退不了任何片子：[${c[0]}]"
            }
            val year = c[1].trim().ifBlank { null }
            if (seen.add(mergeKey(title, year))) out.add(TitleYearPair(title, year))
        }
        return out
    }

    /** 收尾自校验：盘上的表和台账推出的表差在哪一行 */
    fun drift(diskText: String?, derivedText: String): String? {
        if (diskText == null) return "盘上没有派生表：装机依据还没写出来"
        val a = diskText.split("\n")
        val b = derivedText.split("\n")
        if (a == b) return null
        val n = minOf(a.size, b.size)
        for (i in 0 until n) if (a[i] != b[i]) {
            return "第 ${i + 1} 行不一致：盘上[${a[i]}] 应为[${b[i]}]"
        }
        return "第 ${n + 1} 行起行数不同：盘上 ${a.size} 行 / 应为 ${b.size} 行"
    }
}
