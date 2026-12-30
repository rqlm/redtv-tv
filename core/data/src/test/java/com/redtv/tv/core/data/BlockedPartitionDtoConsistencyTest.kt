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
 * 2. 来源、分类和简介随拦停行读取。查询、行映射、DTO 和卡片一起变更。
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

    @Test
    fun `拦停分区带来源分类及简介供人工判断`() {
        assertEquals(
            listOf("videoId", "title", "year", "lineCount", "collectedAt", "sourceName", "category", "synopsis"),
            BlockedItemDto::class.java.declaredFields
                .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
                .map { it.name }
        )
    }

    @Test
    fun `拦停一页分别报告总量与能否继续翻页`() {
        assertEquals(listOf("items", "total", "hasMore"), BlockedPageDto::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.name })
    }
}
