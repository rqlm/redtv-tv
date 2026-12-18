package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P3 拆分（2026-12-18）：[PlayUrlParser] 独立单测。
 * 覆盖 CMS 播放串的三种形态（`$` 成对 / `#` 分隔 / 无分隔单地址）、`$$$` 多线路分块、
 * 以及新建前的「可播线路」与「集数形态」判据。行为口径与拆分前 CollectorService 私有实现一致。
 */
class PlayUrlParserTest {

    private fun item(playUrl: String) = CmsVideoItem(vodId = "1", name = "测试剧", playUrl = playUrl)

    @Test
    fun `dollar 成对的播放串按集名地址两两解析`() {
        val eps = PlayUrlParser.parseEpisodes("第1集\$https://cdn/a1.m3u8\$第2集\$https://cdn/a2.m3u8")
        assertEquals(
            listOf(
                PlayUrlParser.EpisodeEntry("第1集", "https://cdn/a1.m3u8"),
                PlayUrlParser.EpisodeEntry("第2集", "https://cdn/a2.m3u8"),
            ),
            eps
        )
    }

    @Test
    fun `井号分隔的播放串逐段解析且空段不产出条目`() {
        val eps = PlayUrlParser.parseEpisodes("第1集\$https://cdn/a1.m3u8##第2集\$https://cdn/a2.m3u8#")
        assertEquals(2, eps.size)
        assertEquals("第1集", eps[0].name)
        assertEquals("https://cdn/a2.m3u8", eps[1].url)
    }

    @Test
    fun `井号段只有地址时集名为空串`() {
        val eps = PlayUrlParser.parseEpisodes("https://cdn/only.m3u8#第2集\$https://cdn/a2.m3u8")
        assertEquals(listOf("", "第2集"), eps.map { it.name })
        assertEquals("https://cdn/only.m3u8", eps[0].url)
    }

    @Test
    fun `没有分隔符的播放串按单集地址解析`() {
        val eps = PlayUrlParser.parseEpisodes("  https://cdn/single.mp4  ")
        assertEquals(listOf(PlayUrlParser.EpisodeEntry("", "https://cdn/single.mp4")), eps)
    }

    @Test
    fun `空白或残缺的播放串解析不出条目`() {
        assertTrue(PlayUrlParser.parseEpisodes("").isEmpty())
        assertTrue(PlayUrlParser.parseEpisodes("第1集\$").isEmpty())
        assertTrue(PlayUrlParser.parseEpisodes("   ").isEmpty())
    }

    @Test
    fun `三美元符号分块并忽略空白块`() {
        val blocks = PlayUrlParser.splitPlayUrlBlocks("线路一\$\$\$\$\$\$线路二\$\$\$")
        assertEquals(listOf("线路一", "线路二"), blocks)
    }

    @Test
    fun `可播线路判据拒绝空串与无地址的残缺串`() {
        assertTrue(PlayUrlParser.hasPlayableLine(item("第1集\$https://cdn/a1.m3u8")))
        assertTrue(PlayUrlParser.hasPlayableLine(item("https://cdn/single.mp4")))
        assertFalse(PlayUrlParser.hasPlayableLine(item("")))
        assertFalse(PlayUrlParser.hasPlayableLine(item("第1集\$")))
        assertFalse(PlayUrlParser.hasPlayableLine(item("第1集\$#第2集\$")))
        assertFalse(PlayUrlParser.hasPlayableLine(item("\$\$\$")))
    }

    @Test
    fun `集数形态取最长线路的集名跨度`() {
        assertEquals(0, PlayUrlParser.maxEpisodeCount(item("")))
        assertEquals(1, PlayUrlParser.maxEpisodeCount(item("https://cdn/single.mp4")))
        assertEquals(
            2,
            PlayUrlParser.maxEpisodeCount(item("第1集\$https://cdn/a1.m3u8\$第2集\$https://cdn/a2.m3u8"))
        )
        // 多线路取最长那条
        val multi = "第1集\$https://cdn/a1.m3u8\$\$\$" +
            "第1集\$https://cdn/b1.m3u8\$第2集\$https://cdn/b2.m3u8\$第3集\$https://cdn/b3.m3u8"
        assertEquals(3, PlayUrlParser.maxEpisodeCount(item(multi)))
    }
}
