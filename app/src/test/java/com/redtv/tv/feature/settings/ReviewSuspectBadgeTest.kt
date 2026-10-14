package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.ReviewItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 角标是纯函数：输入只有 DTO 的两个新字段，所以不需要模型、不需要 Android 上下文，
 * 页面上那一行字长什么样在这里就钉死了。
 */
class ReviewSuspectBadgeTest {

    @Test
    fun `没打分时不出角标`() {
        assertNull(suspectBadge(ReviewItemDto(videoId = 1, title = "亮剑")))
    }

    @Test
    fun `打了对半分但没命中任何特征时也不出角标`() {
        assertNull(suspectBadge(ReviewItemDto(videoId = 1, title = "亮剑", notRedScore = 0.5, notRedReason = "")))
    }

    @Test
    fun `命中特征时角标写清分数与原因`() {
        val item = ReviewItemDto(videoId = 1, title = "总裁的替身新娘", notRedScore = 0.78, notRedReason = "总裁")
        assertEquals("疑似非红 78% · 题名里的「总裁」", suspectBadge(item))
    }

    @Test
    fun `分数取整并钳在 0 到 100 之间`() {
        assertEquals(
            "疑似非红 100% · 题名里的「和离」",
            suspectBadge(ReviewItemDto(notRedScore = 0.99999, notRedReason = "和离"))
        )
        assertEquals(
            "疑似非红 0% · 题名里的「特战」",
            suspectBadge(ReviewItemDto(notRedScore = 0.001, notRedReason = "特战"))
        )
    }
}
