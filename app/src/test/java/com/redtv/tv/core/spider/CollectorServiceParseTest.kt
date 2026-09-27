package com.redtv.tv.core.spider

import android.content.Context
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 采集服务的纯解析逻辑（private 函数经反射锁定行为，不改生产代码可见性）。
 */
class CollectorServiceParseTest {

    private val service = CollectorService(mockk<Context>())

    @Suppress("UNCHECKED_CAST")
    private fun parseEpisodes(playUrl: String): List<Pair<String, String>> {
        val m = CollectorService::class.java.getDeclaredMethod("parseEpisodes", String::class.java)
        m.isAccessible = true
        return (m.invoke(service, playUrl) as List<Any>).map { entry ->
            val name = entry.javaClass.getDeclaredMethod("getName").apply { isAccessible = true }.invoke(entry)
            val url = entry.javaClass.getDeclaredMethod("getUrl").apply { isAccessible = true }.invoke(entry)
            name as String to url as String
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun splitBlocks(playUrl: String): List<String> {
        val m = CollectorService::class.java.getDeclaredMethod("splitPlayUrlBlocks", String::class.java)
        m.isAccessible = true
        return m.invoke(service, playUrl) as List<String>
    }

    // ---- parseEpisodes ----

    @Test
    fun `标准格式解析出集名与URL`() {
        val result = parseEpisodes("第1集\$https://a.com/1.m3u8#第2集\$https://a.com/2.m3u8")
        assertEquals(
            listOf("第1集" to "https://a.com/1.m3u8", "第2集" to "https://a.com/2.m3u8"),
            result
        )
    }

    @Test
    fun `无集名段以空名收录`() {
        val result = parseEpisodes("第1集\$https://a.com/1#https://a.com/2")
        assertEquals(listOf("第1集" to "https://a.com/1", "" to "https://a.com/2"), result)
    }

    @Test
    fun `空串与纯分隔符返回空列表`() {
        assertTrue(parseEpisodes("").isEmpty())
        assertTrue(parseEpisodes("###").isEmpty())
    }

    @Test
    fun `混排格式无井号时按名URL交替正确配对`() {
        // 修复回归：曾误走标准分支把后续集名并入首条 URL
        val result = parseEpisodes("第1集\$https://a.com/1\$第2集\$https://a.com/2")
        assertEquals(
            listOf("第1集" to "https://a.com/1", "第2集" to "https://a.com/2"),
            result
        )
    }

    @Test
    fun `混排格式空集名占位时以空名收录`() {
        val result = parseEpisodes("第1集\$https://a.com/1\$\$https://a.com/2")
        assertEquals(listOf("第1集" to "https://a.com/1", "" to "https://a.com/2"), result)
    }

    @Test
    fun `无井号无美元符的裸单URL以空名收录`() {
        assertEquals(listOf("" to "https://a.com/1.m3u8"), parseEpisodes("https://a.com/1.m3u8"))
    }

    // ---- splitPlayUrlBlocks ----

    @Test
    fun `单线路无三美元分隔时整串是一块`() {
        assertEquals(
            listOf("第1集\$https://a.com/1#第2集\$https://a.com/2"),
            splitBlocks("第1集\$https://a.com/1#第2集\$https://a.com/2")
        )
    }

    @Test
    fun `多线路按三美元切成等数量块`() {
        val blocks = splitBlocks("第1集\$u1#第2集\$u2\$\$\$第1集\$v1#第2集\$v2")
        assertEquals(listOf("第1集\$u1#第2集\$u2", "第1集\$v1#第2集\$v2"), blocks)
    }

    @Test
    fun `空串返回空块`() {
        assertTrue(splitBlocks("").isEmpty())
        assertTrue(splitBlocks("\$\$\$").isEmpty())
    }

    @Test
    fun `回归 每条线路都保留自己的第1集且URL不被吞并`() {
        // 真实报文（火狐资源《王牌部队》）：两条线路以 $$$ 相连，
        // 旧的摊平均分逻辑会把第二条线路的"第1集"并进第一条末集的 URL，表现为"很多影视没有第1集"
        val playUrl = "第40集\$https://a.com/last\$\$\$第1集\$https://a.com/e1#第2集\$https://a.com/e2"
        val lines = splitBlocks(playUrl).map { parseEpisodes(it) }

        assertEquals(2, lines.size)
        assertEquals("第40集" to "https://a.com/last", lines[0][0])
        assertEquals("第1集" to "https://a.com/e1", lines[1][0])
        assertTrue(lines.flatten().none { "\$" in it.second })
    }
}
