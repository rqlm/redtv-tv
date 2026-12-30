package com.redtv.tv.feature.player

import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 集数口径：全剧按集号合并，另计当前线路，二者不等时文案须各自标明。
 */
class EpisodeLabelTest {

    private fun line(key: String, count: Int) =
        LineDto(key, key, 0, (1..count).map { EpisodeDto(it, "第${it}集") })

    private fun state(vararg lines: LineDto, current: String) = PlayerUiState(
        videoId = 1,
        episodeIndex = 2,
        episodes = lines.first { it.lineKey == current }.episodes,
        lines = lines.toList()
    )

    @Test
    fun `各线路集数一致时只显示一个总数`() {
        val s = state(line("a", 41), line("b", 41), current = "a")
        assertEquals("第2集 · 共41集", episodeLabel(s))
    }

    @Test
    fun `当前线路缺集时标出全剧与本线两个口径`() {
        val s = state(line("a", 41), line("b", 42), current = "a")
        assertEquals("第2集 · 共42集 · 本线41集", episodeLabel(s))
    }

    @Test
    fun `线路列表为空时退回当前集数不显示空口径`() {
        val s = PlayerUiState(videoId = 1, episodeIndex = 3, episodes = line("a", 9).episodes)
        assertEquals("第3集 · 共9集", episodeLabel(s))
    }

    @Test
    fun `互补线路按集号去重合并而非最长线路长度`() {
        val a = line("a", 2)
        val b = line("b", 3).copy(episodes = line("b", 3).episodes.drop(1))
        assertEquals("第2集 · 共3集 · 本线2集", episodeLabel(state(a, b, current = "b")))
    }

    @Test
    fun `打包视频按范围覆盖计数且标明当前段`() {
        val packed = line("a", 2).copy(episodes = listOf(
            EpisodeDto(20, "第1-20集"), EpisodeDto(40, "第21-40集完结")
        ))
        val s = state(packed, current = "a").copy(episodeIndex = 40)
        assertEquals("第21–40集 · 共40集", episodeLabel(s))
    }

    @Test
    fun `缺集目录只报实际可播数量`() {
        val sparse = line("a", 3).copy(episodes = listOf(EpisodeDto(1), EpisodeDto(3)))
        val s = state(sparse, current = "a").copy(episodeIndex = 3)
        assertEquals("第3集 · 可播2集", episodeLabel(s))
    }
}
