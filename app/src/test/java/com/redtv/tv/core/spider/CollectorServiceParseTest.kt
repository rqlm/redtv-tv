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

    private fun newEpisodeEntry(name: String, url: String): Any {
        val cls = Class.forName("com.redtv.tv.core.spider.CollectorService\$EpisodeEntry")
        val ctor = cls.getDeclaredConstructor(String::class.java, String::class.java)
        ctor.isAccessible = true
        return ctor.newInstance(name, url)
    }

    @Suppress("UNCHECKED_CAST")
    private fun distribute(fromList: List<String>, episodes: List<Any>): List<Pair<String, List<Pair<String, String>>>> {
        val m = CollectorService::class.java.getDeclaredMethod(
            "distributeEpisodesToLines", List::class.java, List::class.java, String::class.java
        )
        m.isAccessible = true
        return (m.invoke(service, fromList, episodes, "测试剧") as List<Pair<String, List<Any>>>).map { (line, eps) ->
            line to eps.map { e ->
                val name = e.javaClass.getDeclaredMethod("getName").apply { isAccessible = true }.invoke(e)
                val url = e.javaClass.getDeclaredMethod("getUrl").apply { isAccessible = true }.invoke(e)
                name as String to url as String
            }
        }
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

    // ---- distributeEpisodesToLines ----

    @Test
    fun `空输入返回空`() {
        assertTrue(distribute(emptyList(), listOf(newEpisodeEntry("1", "u1"))).isEmpty())
        assertTrue(distribute(listOf("线路A"), emptyList()).isEmpty())
    }

    @Test
    fun `单线路全量归一`() {
        val eps = listOf(newEpisodeEntry("1", "u1"), newEpisodeEntry("2", "u2"))
        val result = distribute(listOf("线路A"), eps)
        assertEquals(1, result.size)
        assertEquals(2, result[0].second.size)
    }

    @Test
    fun `多线路均匀分配余数前置`() {
        val eps = (1..7).map { newEpisodeEntry("集$it", "u$it") }
        val result = distribute(listOf("A", "B", "C"), eps)
        assertEquals(listOf(3, 2, 2), result.map { it.second.size })
        assertEquals("集1", result[0].second[0].first)
        assertEquals("集4", result[1].second[0].first)
        assertEquals("集6", result[2].second[0].first)
    }

    @Test
    fun `线路数多于集数时只保留非空线路`() {
        val eps = listOf(newEpisodeEntry("1", "u1"))
        val result = distribute(listOf("A", "B", "C"), eps)
        assertEquals(listOf("A"), result.map { it.first })
    }
}
