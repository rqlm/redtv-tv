package com.redtv.tv.ui.components

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 需求②（2026-10-31）+ #2（2026-11-01）的接线守卫：标题那一格必须**同时**用上样式对象给的
 * 白底和黑字——只改 `VideoCardStyle` 不接线等于没改，而白底配 onSurface（深色主题下接近白）
 * 就是白底白字，用户看到的是整条标题消失。
 *
 * 为什么是源码守卫而不是 Compose UI 测试：本模块没有 Robolectric / ui-test 依赖，
 * connectedAndroidTest 又硬禁止（护片库）。条的圆角、内边距、跑马灯观感由雷电设备轮截图判读；
 * 这里钉的是"接线还在"——有人把 background 或 color 换回主题色时先红。
 */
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
    fun `标题底色取自样式对象`() {
        assertTrue("标题格没挂 VideoCardStyle.titleBackgroundArgb(highlighted)：动态白底没接上",
            titleBlock().contains("titleBackgroundArgb(highlighted)"))
    }

    @Test
    fun `标题字色取自样式对象而不是主题 onSurface`() {
        val block = titleBlock()
        assertTrue("标题字色没走 VideoCardStyle.titleTextArgb(highlighted, …)：聚焦白底下要用黑字",
            block.contains("titleTextArgb(highlighted"))
        assertTrue("标题字色仍从 colorScheme.onSurface 取：白底白字",
            Regex("""color\s*=\s*MaterialTheme\.colorScheme\.onSurface""").containsMatchIn(block).not())
    }
}
