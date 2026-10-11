package com.redtv.tv.core.spider

/**
 * 采集候选：这一轮要去这个源的哪些"分类"里翻。
 *
 * 两条腿，缺一不可（2026-10-11 实测 + 用户裁定）：
 * - **国产剧族**：抗战剧真正住着的分类（国产剧/大陆剧/内地剧，另有几乎全空的父类），
 *   19/19 站各有且仅有一个非空族分类，pagecount 73~2,089，合计 8,322 页。这条按接口自己的最大深度铺到底。
 * - **全站混排 `0`**：不带 `t=` 的最新混排流，是今天唯一在跑的那条路（`redTypeIds` 恒为空 ⇒ 一直在走兜底），
 *   兜住了源站把剧挂在"TV剧/其他/网剧"这类非族分类里的情况。撤掉它就是覆盖回退，所以保留；
 *   但它按最新混排、放开到接口最大要拿 19×5000 次请求换回一堆电影/动漫/综艺噪声，深度维持今天的 200 页不变。
 *
 * 只放大"去哪些分类看"，不放大"要不要收这一条"：条目级闸门（classify / 各黑名单 / 形态闸门 / 简介闸门）
 * 一条都没放松。境外剧族不进候选，是因为它们条目级 area 闸门本来就拒，多跑上万次请求不值。
 */
internal object CategoryScope {

    /** 全站混排流的 typeId（不带 `t=` 参数），也是"不知道有多少分类"时的兜底入口 */
    const val SITE_FEED_TYPE_ID = 0

    /**
     * 国产剧族的精确整名。父类「电视剧/连续剧」实测 14/19 站 total=0（分类是空的），
     * 留着是为了源站把剧挂回父类时照样进得来。
     */
    private val CHINESE_DRAMA_NAMES = setOf("国产剧", "大陆剧", "内地剧", "电视剧", "连续剧")

    /** 整名匹配，不做前缀/模糊：源站里"短剧大全""AI漫剧"这类沾"剧"字的名字一模糊就灌进网文体裁 */
    fun isChineseDramaCategory(name: String): Boolean = name.trim() in CHINESE_DRAMA_NAMES

    /**
     * 本轮要遍历的 typeId：族分类（按编号稳定排序）+ 恒在末尾的全站混排。
     *
     * 为什么按 typeId 排序而不是沿用分类表顺序：源站新增分类会插到前面，顺序一抖，
     * 断点续跑的 resumeIndex 就跟着抖，同一个类会被反复从头铺。
     */
    fun candidateTypes(types: List<CmsType>): List<Int> = types
        .filter { isChineseDramaCategory(it.name) }
        .map { it.id }
        .distinct()
        .sorted()
        .plus(SITE_FEED_TYPE_ID)
        .distinct()

    /** 这个候选是全站混排还是真正的分类：深度口径不同（见 PageWindow.pageLimit） */
    fun isSiteFeed(typeId: Int): Boolean = typeId == SITE_FEED_TYPE_ID
}
