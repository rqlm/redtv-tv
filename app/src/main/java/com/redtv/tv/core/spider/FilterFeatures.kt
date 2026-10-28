package com.redtv.tv.core.spider

/**
 * 模型特征域：两个命名空间，同一套 2/3/4 字连续片段。
 *
 * - `t:` = 归一化题名的片段（旧模型的无前缀片段在 `FilterModel.parse` 里映射到这里）
 * - `d:` = 简介按字母表切段后的片段（先用简介，题名只在简介不足时兜底）
 *
 * 这份文件必须保持纯 Kotlin（一个 Android import 都不许有）：`:tools:trainer` 直接编这同一份，
 * 否则就会出现"电脑按一种特征训练、盒子按另一种特征打分"的静默漂移。
 */
object FilterFeatures {

    const val TITLE_PREFIX = "t:"
    const val DESC_PREFIX = "d:"
    const val DESC_MAX_CHARS = 200
    const val DESC_MIN_CHARS = 30

    private val SIZES = intArrayOf(2, 3, 4)
    private val HTML_TAG = Regex("<[^>]*>")
    private val NUMERIC_ENTITY = Regex("&#(\\d+);")
    private val RESIDUAL_ENTITY = Regex("&[#A-Za-z][A-Za-z0-9]*;")
    private val TRAILING_YEAR = Regex("\\s*[(（]?\\d{4}[)）]?$")
    private val NAMED_ENTITIES = listOf(
        "&quot;" to "\"", "&amp;" to "&", "&lt;" to "<",
        "&gt;" to ">", "&apos;" to "'", "&nbsp;" to " "
    )

    /** 旧形状：无前缀、无字母表过滤。`of` 的既有测试与哨兵口径都依赖它 */
    fun of(normTitle: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (n in SIZES) {
            if (normTitle.length < n) continue
            for (i in 0..normTitle.length - n) out.add(normTitle.substring(i, i + n))
        }
        return out
    }

    fun titleFeatures(title: String): Set<String> =
        of(VideoNormalizer.normTitle(title)).mapTo(LinkedHashSet()) { TITLE_PREFIX + it }

    data class Synopsis(val features: Set<String>, val effectiveChars: Int)

    /**
     * 顺序是硬口径（换序会改变片段集合，属于静默漂移）：
     * 截 200 → 去 HTML → 数字实体 → 命名实体 → 残留实体兜底 → 再去一次 HTML
     * → 反复剥片名 → `trimEnd()` 后删结尾年份 → 按字母表切段 → 2/3/4 字片段加 `d:`。
     *
     * 数字实体只还原可解析且落在 `1..0xFFFF`、非代理区的码点，其余换成一个空格；
     * 残留实体兜底负责 `&mdash;`/`&hellip;`/`&#x1F600;` 之类，避免实体名混进特征或有效字数。
     * [Synopsis.effectiveChars] 是**路由判据**：第 8 步（切段）所有段长度之和，
     * 已扣掉 HTML、标点、片名。
     */
    fun synopsisFeatures(title: String, rawDesc: String): Synopsis {
        var text = rawDesc.take(DESC_MAX_CHARS)
        text = HTML_TAG.replace(text, "")
        text = NUMERIC_ENTITY.replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 1..0xFFFF && cp !in 0xD800..0xDFFF) {
                cp.toChar().toString()
            } else {
                " "
            }
        }
        for ((k, v) in NAMED_ENTITIES) text = text.replace(k, v)
        text = RESIDUAL_ENTITY.replace(text, " ")
        text = HTML_TAG.replace(text, "")
        text = stripTitle(text, title)
        text = TRAILING_YEAR.replace(text.trimEnd(), "")

        val segments = ArrayList<String>()
        val cur = StringBuilder()
        for (c in text) {
            if (isEffective(c)) cur.append(c)
            else if (cur.isNotEmpty()) { segments.add(cur.toString()); cur.setLength(0) }
        }
        if (cur.isNotEmpty()) segments.add(cur.toString())

        val out = LinkedHashSet<String>()
        var total = 0
        for (seg in segments) {
            total += seg.length
            for (n in SIZES) {
                if (seg.length < n) continue
                for (i in 0..seg.length - n) out.add(DESC_PREFIX + seg.substring(i, i + n))
            }
        }
        return Synopsis(out, total)
    }

    private fun isEffective(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'

    /** 反复删除原题名与 normTitle（长度 ≥ 2 才删），循环上限 5 次 */
    private fun stripTitle(text: String, title: String): String {
        val needles = listOf(title.trim(), VideoNormalizer.normTitle(title))
            .filter { it.length >= 2 }.distinct()
        if (needles.isEmpty()) return text
        var t = text
        var guard = 0
        var changed = true
        while (changed && guard < 5) {
            changed = false
            for (n in needles) {
                if (t.contains(n)) { t = t.replace(n, " "); changed = true }
            }
            guard++
        }
        return t
    }
}
