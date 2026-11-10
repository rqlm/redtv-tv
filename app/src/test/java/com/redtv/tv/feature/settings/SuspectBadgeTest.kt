package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.common.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 角标上的**证据来源**是三态的，不是写死一句「题名里的」。
 *
 * 为什么要分：这一版模型判断依据是简介、题名只在简介不够长时兜底。同一个 91% 挂在两种来源上，
 * 人该怎么裁是两件事——
 * - 「简介里的『谍战』」：证据是剧情简介，题名看着再红也不相干；
 * - 「题名（简介不足）里的『谍战』」：盒子装了会看简介的模型，但**这一条**的简介不够 30 字，
 *   于是退回题名——先补简介再看，别急着清退；
 * - 「题名里的『谍战』」：装的是旧模型，压根没有简介通道。
 * 合成一级的话，第二种会被读成第三种，而这两种的处置恰好相反。
 *
 * 三条夹具都走**旧通道**（新通道没有片段证据，见 [ReviewSuspectBadgeTest]）。DTO 里存的是符合度，
 * 页面上那句报的是非红置信度，所以 [item] 的入参按人眼看到的百分比给，内部换算成 `1.0 - 疑似度`。
 */
class SuspectBadgeTest {

    private fun item(suspect: Double, reason: String, source: String) =
        ReviewItemDto(
            videoId = 1, title = "面具", year = "2002", synopsis = "", category = "",
            sourceName = "", lineCount = 1, episodeCount = 20, collectedAt = 0,
            doubanListed = false, synopsisListed = false,
            redFit = 1.0 - suspect, notRedReason = reason, notRedReasonSource = source
        )

    @Test
    fun `简介通道的角标写简介里的`() {
        assertEquals("疑似非红 91% · 简介里的「谍战」", suspectBadge(item(0.91, "谍战", "synopsis")))
    }

    @Test
    fun `题名兜底的角标写明简介不足`() {
        assertEquals(
            "疑似非红 91% · 题名（简介不足）里的「谍战」",
            suspectBadge(item(0.91, "谍战", "title_fallback"))
        )
    }

    @Test
    fun `旧模型只写题名里的`() {
        assertEquals("疑似非红 91% · 题名里的「谍战」", suspectBadge(item(0.91, "谍战", "title")))
    }

    @Test
    fun `没算或没命中不挂角标`() {
        assertEquals(null, suspectBadge(item(0.91, "谍战", "").copy(redFit = FilterModel.UNSCORED)))
        assertEquals(null, suspectBadge(item(0.91, "", "")))
    }
}
