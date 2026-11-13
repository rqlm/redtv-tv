package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * 两个分区读的是同一张 `tb_video`，一边叫复查队列（`status=1`）、一边叫模型拦截（`status=0`）。
 * 它们的 DTO 是两份独立声明，页面各画各的卡——所以这里钉两件事：
 *
 * 1. **拦停分区不得有复查分区没有的列**（同名列还必须同类型）。否则"这一列在两个分区里
 *    到底是同一个意思"就没人保证了，页面上会出现同一个词两种口径。
 * 2. **拦停分区的列数就是页面上用得上的那五列**。少列是有意的（卡片只给"它是谁、什么时候进来的、
 *    几条线路"，不给简介不给豆瓣证据），加列必须四处一起动：`getBlockedRows` 的 SELECT、
 *    `BlockedRow`、`LocalRepository` 的映射、`BlockedCard`。这条守卫就是把"漏改一处"变成一次红灯。
 *
 * 两条都是源文本/类型层面的守卫，不需要 Android 上下文，也不碰片库。
 */
class BlockedPartitionDtoConsistencyTest {

    private fun fieldMap(type: Class<*>): Map<String, Class<*>> =
        type.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .associate { it.name to it.type }

    @Test
    fun `拦停分区的每一列复查分区都有且同类型`() {
        val blocked = fieldMap(BlockedItemDto::class.java)
        val review = fieldMap(ReviewItemDto::class.java)
        blocked.forEach { (name, type) ->
            val reviewType = review[name]
            assertTrue("《$name》只有拦停分区有，复查分区没有这一列", reviewType != null)
            assertEquals("《$name》在两个分区类型不同（拦停 ${type.name} / 复查 ${reviewType!!.name}）", reviewType, type)
        }
    }

    /**
     * 有意为之的少列：`sourceName`/`synopsis`/`episodeCount`/两份豆瓣证据/模型分都只在复查分区。
     * 拦停卡片因此要写「来源未知」——那是 DTO 真的没有这一列，不是页面忘了显示（见 ReviewScreen 的注释）。
     */
    @Test
    fun `拦停分区只声明页面上用得上的五列`() {
        assertEquals(
            listOf("videoId", "title", "year", "lineCount", "collectedAt"),
            BlockedItemDto::class.java.declaredFields
                .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
                .map { it.name }
        )
    }

    /** 一页的形状：条目列表 + 总数。页脚那句「共 N 条，这里显示 M 条」靠 total，不许有人把它算进 items 里 */
    @Test
    fun `拦停一页只有条目和总数两样东西`() {
        assertEquals(listOf("items", "total"), BlockedPageDto::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.name })
    }
}
