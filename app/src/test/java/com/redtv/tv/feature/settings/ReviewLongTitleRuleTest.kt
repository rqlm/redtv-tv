package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.spider.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 复查页的"长标题"线索：题名长得不像剧名，就标红让人盯一眼——**只标不拒**，
 * 它不参与任何入库判定，也不是第三份豆瓣证据。
 *
 * 阈值 12 字来自实测：库内 876 条活条目最长题名 11 字，≥12 字一条没有，所以对存量零连坐；
 * 而撞进来的网文短剧题名（"携女和离，我转身嫁给大将军"那一族）恰好长在这个区间。
 */
class ReviewLongTitleRuleTest {

    @Test
    fun `长度按归一后的字数算，书名号与空格不计`() {
        assertFalse(VideoNormalizer.isLongTitle("一二三四五六七八九十甲")) // 11 字：库里最长的一档
        assertTrue(VideoNormalizer.isLongTitle("《一二三四五六七八九十 甲乙》")) // 去符号正好 12 字
    }

    @Test
    fun `长标题单独也能构成要盯的理由，但不改豆瓣证据那句话`() {
        val listed = ReviewItemDto(videoId = 1, title = "亮剑", doubanListed = true, synopsisListed = true)
        val longButListed = listed.copy(title = "一二三四五六七八九十甲乙")
        val noEvidence = ReviewItemDto(videoId = 2, title = "亮剑")

        assertFalse("豆瓣双证据齐全且题名正常的不该标红", listed.needsAttention)
        assertTrue("豆瓣证据齐全但题名反常的也要标红", longButListed.needsAttention)
        assertTrue("豆瓣证据全缺的照旧标红", noEvidence.needsAttention)

        // 证据那句只说豆瓣；长标题是挂在后面的独立一句，不混成"有证据/无证据"
        assertEquals("豆瓣片单与简介总表都有同名条目", evidenceText(listed))
        assertEquals(
            "豆瓣片单与简介总表都有同名条目；题名超过 12 字，不像剧名",
            evidenceText(longButListed)
        )
        assertEquals(
            "无豆瓣证据：片单和简介总表都查不到这个名字",
            evidenceText(noEvidence)
        )
    }
}
