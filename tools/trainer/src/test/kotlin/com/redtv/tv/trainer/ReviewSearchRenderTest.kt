package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 搜索命中行的渲染（spec §11.4）。
 *
 * 键 = `normTitle(题名) + "|" + 年份`，而 `VideoNormalizer.normTitle` 只去掉空白与成对括号，
 * 并不滤掉 `"` `<` `>` `=`：源站题名 `x"onmouseover="alert(1)` 归一后原样保留双引号。
 * 键一旦拼进 inline handler 的 JS 字面量（`onclick="pull('…')"`），就能闭合属性、塞进事件属性；
 * 页面 CSP 是 `script-src 'unsafe-inline'`，等于放行，于是爬来的题名能在有同源写权限的
 * 裁决窗口里执行脚本（改台账、清退片库、触发重训）。
 *
 * 修法：键不再进 JS 源码，只以转义后的 `data-key` 属性传，JS 侧从属性取回。
 */
class ReviewSearchRenderTest {

    private val evilKey = "x\"onmouseover=\"alert(1)|2026"
    private val evilTitle = "<script>alert(1)</script>"

    private fun hit(key: String = evilKey, title: String = evilTitle) =
        SearchHit(key = key, title = title, year = "2026", verdict = Verdict.NOTRED)

    /** 浏览器读属性值时会先解实体，这里照着解一遍 */
    private fun decodeEntities(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")

    private fun attrValue(html: String, name: String): String {
        val m = Regex(name + "=\"([^\"]*)\"").find(html)
        assertTrue("页面里没有 $name 属性：$html", m != null)
        return decodeEntities(m!!.groupValues[1])
    }

    @Test
    fun `搜索命中的键不进 JS 源码`() {
        val html = ReviewPage.searchHits(listOf(hit()))
        assertFalse("键不许拼进 JS 字面量：$html", html.contains("pull('"))
        assertFalse("原键不许裸奔进 HTML：$html", html.contains(evilKey))
        assertTrue("键只以属性传：$html", html.contains("data-key="))
    }

    @Test
    fun `浏览器解码后 data-key 与原键逐字相同`() {
        val html = ReviewPage.searchHits(listOf(hit()))
        assertEquals("键经一次属性往返必须原样回来，否则拉回重裁会查无此键", evilKey, attrValue(html, "data-key"))
    }

    @Test
    fun `点击处理从属性取键而不是从源码字面量取`() {
        val html = ReviewPage.searchHits(listOf(hit()))
        val onclick = Regex("onclick=\"([^\"]*)\"").find(html)
        assertTrue("命中行必须有 onclick：$html", onclick != null)
        val handler = onclick!!.groupValues[1]
        assertTrue("onclick 必须从 data-key 属性取键：$handler", handler.contains("data-key"))
        assertFalse("onclick 里不许出现字面量键：$handler", handler.contains(evilKey))
    }

    @Test
    fun `命中行的题名不变成真标签`() {
        val html = ReviewPage.searchHits(listOf(hit()))
        assertFalse("题名里的标签必须转义：$html", html.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;"))
    }

    /**
     * 源码形状守卫：把键插值进 JS 字面量这件事本身不许再出现在渲染路径上。
     * 单元测试盯的是产物，形状守卫盯的是接线——两者分工不同，缺一不可。
     *
     * 守卫认的是 `pull('${`（有插值的那种），不是 `pull('`：后者连注释里举例说明的字样都会误伤。
     */
    @Test
    fun `渲染路径的源码里不许再把键插值进 JS 字面量`() {
        val dir = java.io.File(trainerRepoRoot(), "tools/trainer/src/main/kotlin/com/redtv/tv/trainer")
        val hits = (dir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }).flatMap { f ->
            f.readText(Charsets.UTF_8).lineSequence()
                .withIndex()
                .filter { (_, l) -> l.contains("pull('\${") }
                .map { (i, l) -> "${f.name}:${i + 1} ${l.trim()}" }
                .toList()
        }.toList()
        assertEquals("键又进了 JS 字面量：\n${hits.joinToString("\n")}", emptyList<String>(), hits)
    }
}
