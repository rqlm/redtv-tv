package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.spider.FilterModel
import com.redtv.tv.core.spider.FilterRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 角标是纯函数：输入只有 DTO 的那几个模型字段，所以不需要模型、不需要 Android 上下文，
 * 页面上那一行字长什么样在这里就钉死了。
 *
 * B9 之后 `redFit` 是**符合度**（越大越像红色），两条通道的措辞因此分叉：
 * - 新通道（`notRedReasonSource == "mod1"`）说「模型判三态 · 符合度 N%」，它不产出片段证据，
 *   这一句绝不写「某某片段」，免得人去核对一段根本不存在的原文；
 * - 旧 n-gram 通道仍是「疑似非红 N% · 来路里的「片段」」，N 是**非红**置信度，
 *   由 `100 - 符合度百分比` 还原——DTO 里存的是 fit = 1 - 非红置信度，翻回来才是人熟悉的那句。
 */
class ReviewSuspectBadgeTest {

    @Test
    fun `没打分时不出角标`() {
        assertNull(suspectBadge(ReviewItemDto(videoId = 1, title = "亮剑")))
    }

    @Test
    fun `打了对半分但没命中任何特征时也不出角标`() {
        assertNull(suspectBadge(ReviewItemDto(videoId = 1, title = "亮剑", redFit = 0.5, notRedReason = "")))
    }

    @Test
    fun `命中特征时角标写清分数与原因`() {
        val item = ReviewItemDto(
            videoId = 1, title = "总裁的替身新娘",
            redFit = 1.0 - 0.78, notRedReason = "总裁", notRedReasonSource = "title"
        )
        assertEquals("疑似非红 78% · 题名里的「总裁」", suspectBadge(item))
    }

    @Test
    fun `旧通道百分比由符合度取整还原`() {
        // 夹具按旧通道的换算写：fit = 1 - 非红置信度，所以非红 99.999% 是 fit 0.00001。
        // 旧通道 fit ≤ 0.5（见 FilterModel.kt:31「闭区间 [0.5, 1.0]」⇒ fit=1-score ≤ 0.5），
        // 这两条钉的是四舍五入与还原公式，碰不到 coerceIn 的端点——钳位的牙由下面那条越界用例单独钉。
        assertEquals(
            "疑似非红 100% · 题名里的「和离」",
            suspectBadge(ReviewItemDto(redFit = 1.0 - 0.99999, notRedReason = "和离", notRedReasonSource = "title"))
        )
        assertEquals(
            "疑似非红 0% · 题名里的「特战」",
            suspectBadge(ReviewItemDto(redFit = 1.0 - 0.001, notRedReason = "特战", notRedReasonSource = "title"))
        )
    }

    @Test
    fun `新通道只报符合度不编片段`() {
        val item = ReviewItemDto(
            redFit = 0.42,
            notRedReason = "",
            notRedReasonSource = "mod1",
            mod1State = FilterRouter.STATE_DOUBT
        )
        assertEquals("模型判待确认 · 符合度 42%", suspectBadge(item))
    }

    @Test
    fun `新通道判符合时也说得清分数`() {
        val item = ReviewItemDto(redFit = 0.93, notRedReasonSource = "mod1", mod1State = FilterRouter.STATE_FIT)
        assertEquals("模型判符合 · 符合度 93%", suspectBadge(item))
    }

    @Test
    fun `新通道判不符合时说得清分数`() {
        val item = ReviewItemDto(redFit = 0.10, notRedReasonSource = "mod1", mod1State = FilterRouter.STATE_REJECT)
        assertEquals("模型判不符合 · 符合度 10%", suspectBadge(item))
    }

    @Test
    fun `旧通道保留原句且百分比仍是疑似非红`() {
        val item = ReviewItemDto(
            redFit = 1.0 - 0.91,
            notRedReason = "总裁",
            notRedReasonSource = "title",
            mod1State = FilterRouter.STATE_FIT
        )
        assertEquals("疑似非红 91% · 题名里的「总裁」", suspectBadge(item))
    }

    @Test
    fun `没算就不挂角标`() {
        assertNull(suspectBadge(ReviewItemDto(redFit = FilterModel.UNSCORED, notRedReasonSource = "")))
    }

    @Test
    fun `越界分数被钳回上限 100 而不是原样上屏`() {
        // 这是越界分数的兜底，正常路径到不了这里：FilterRouter 已把 NaN/∞/越界改判成 UNSCORED
        //（见 FilterRouter.kt:46），符合度不可能 >1.0。所以这条撞的是 suspectBadge 里
        // .coerceIn(0, 100) 那道兜底本身——删掉它，1.4 就会原样算成 140% 漏上屏。
        val item = ReviewItemDto(
            redFit = 1.4,
            notRedReasonSource = FilterRouter.MODEL_SOURCE,
            mod1State = FilterRouter.STATE_FIT
        )
        assertEquals("模型判符合 · 符合度 100%", suspectBadge(item))
    }
}
