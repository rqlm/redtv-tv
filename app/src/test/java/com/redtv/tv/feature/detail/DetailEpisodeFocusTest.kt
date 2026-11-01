package com.redtv.tv.feature.detail

import com.redtv.tv.core.data.EpisodeDto
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 详情页选集区纯决策（用户 2026-11-01 需求 二.2）的离线钉子。
 */
class DetailEpisodeFocusTest {

    private fun eps(vararg n: Int) = n.map { EpisodeDto(episodeIndex = it) }

    @Test
    fun `看到此集标记用不透明黄`() {
        assertEquals(0xFFFFEB3BL, DetailEpisodeFocus.watchedMarkArgb())
    }

    @Test
    fun `有观看记录时下落点就是那一格`() {
        assertEquals(3, DetailEpisodeFocus.downTargetIndex(eps(1, 2, 3, 4, 5), 4))
    }

    @Test
    fun `没有记录时落第一格`() {
        assertEquals(0, DetailEpisodeFocus.downTargetIndex(eps(1, 2, 3), null))
    }

    @Test
    fun `记录集号不在当前线路里时落第一格不越界`() {
        assertEquals(0, DetailEpisodeFocus.downTargetIndex(eps(1, 2, 3), 9))
    }

    @Test
    fun `空列表也返回0不崩`() {
        assertEquals(0, DetailEpisodeFocus.downTargetIndex(emptyList(), 1))
    }
}
