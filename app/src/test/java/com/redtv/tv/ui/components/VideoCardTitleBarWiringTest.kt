package com.redtv.tv.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 防止标题区重新绘制背景，或绕过聚焦字色的统一决策。 */
class VideoCardTitleBarWiringTest {

    private val source by lazy {
        listOf("src/main/java/com/redtv/tv/ui/components/Components.kt",
            "app/src/main/java/com/redtv/tv/ui/components/Components.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 Components.kt，守卫失效")
    }

    /** 取标题那一格的源码片段（从注释锚到 Text 块收尾） */
    private fun titleBlock(): String {
        val start = source.indexOf("// 标题固定一行")
        assertTrue("找不到标题那一格，守卫失效", start >= 0)
        val end = source.indexOf("CornerChip", start)
        assertTrue("标题块之后结构变了，守卫失效", end > start)
        return source.substring(start, end)
    }

    @Test
    fun `标题区两态均透出页面底色`() {
        assertTrue("标题区不应单独绘制背景", ".background(" !in titleBlock())
    }

    @Test
    fun `标题字色随聚焦状态变化`() {
        assertTrue(titleBlock().contains("VideoCardStyle.titleColor(highlighted"))
    }
}
