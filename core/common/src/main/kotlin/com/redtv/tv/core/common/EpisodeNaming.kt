package com.redtv.tv.core.common

/**
 * 集名口径：火狐系源把 20 集压成一行卖（"第21-40集""第61-80集完结"），
 * 一行一个 URL、一集不落地装不下，所以库里它就只有 3~4 行。
 * 而片库里的"集数"从头到尾都是 `MAX(episode_index)`——首页/详情页徽章、采后复查、
 * 末集判完、单集闸门全读这个数，于是 80 集的剧显示成 3 集。
 *
 * 这里的口径是：**整块都是范围名的线路块，行序号直接取范围右端**
 * （第1-20集→20、第21-40集→40……第61-80集完结→80），这样
 * `MAX(episode_index)` 自然等于真实集数，一处改号，上面所有读数一起对齐，不用新增列。
 * 只要有一行不是范围名，整块就仍按行下标编号，免得改出来的号跟原有行号撞车。
 */
// L4 阶段 A：跨 Gradle 模块消费（data 迁移/spider 判重），internal 不再够用
object EpisodeNaming {

    /** 范围集名："第21-40集""21 - 40集""第61~80集完结""第41至66集" */
    private val RANGE = Regex("(\\d{1,4})\\s*[-~～至到]\\s*(\\d{1,4})\\s*集")

    /** 播放时还需检查相邻两段能否首尾相接。保留反向区间，交给调用方判为编号冲突。 */
    fun rangeOf(name: String?): IntRange? {
        val parts = RANGE.find(name ?: "")?.groupValues ?: return null
        return parts[1].toInt()..parts[2].toInt()
    }

    /** 一行范围名覆盖到的最后一集；不是范围名返回 null */
    fun rangeEnd(name: String?): Int? =
        RANGE.find(name ?: "")?.groupValues?.get(2)?.toIntOrNull()?.takeIf { it > 0 }

    /**
     * 这个块的集名是不是"整块打包"。三个条件缺一不可：
     * ① 每一行都能解出范围右端；② 右端严格递增（不递增说明数据是乱的，改号会撞车）；
     * ③ 最大右端 > 行数（每行只装一集时按行下标已经是对的，没必要动）。
     */
    fun isPackedBlock(names: List<String?>): Boolean {
        if (names.isEmpty()) return false
        val ends = names.map { rangeEnd(it) ?: return false }
        if ((ends.maxOrNull() ?: 0) <= ends.size) return false
        return ends.zipWithNext().all { (a, b) -> b > a }
    }

    /** 块的集数口径：打包块取最大范围右端，普通块就是行数 */
    fun blockEpisodeCount(names: List<String?>): Int =
        if (isPackedBlock(names)) names.mapNotNull { rangeEnd(it) }.maxOrNull() ?: 0 else names.size

    /** 某一行的落库序号：打包块取该行范围右端，普通块保持行下标 + 1 */
    fun episodeIndexOf(names: List<String?>, index: Int): Int =
        if (isPackedBlock(names)) rangeEnd(names[index]) ?: (index + 1) else index + 1
}
