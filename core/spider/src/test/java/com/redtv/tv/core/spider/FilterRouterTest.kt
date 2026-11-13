package com.redtv.tv.core.spider

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.Mod1Scorer
import com.redtv.tv.core.common.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRouterTest {

    private val legacy = FilterModel.EMPTY
    private val longSynopsis = "本剧讲述敌后武工队与日军周旋的故事".repeat(3)

    private fun judge(fit: Double?, synopsis: String = longSynopsis, scorer: Boolean = true): Verdict {
        val s = if (scorer) Mod1Scorer { fit } else null
        return FilterRouter.judge("某剧", synopsis, s, legacy)
    }

    @Test fun `符合线含边界`() {
        assertEquals(FilterRouter.STATE_FIT, judge(0.85).state)
        assertEquals(FilterRouter.STATE_DOUBT, judge(0.849).state)
        assertEquals(1, judge(0.85).status)
    }

    @Test fun `不符合线含边界且 status 归零`() {
        assertEquals(FilterRouter.STATE_REJECT, judge(0.25).state)
        assertEquals(0, judge(0.25).status)
        assertEquals(FilterRouter.STATE_DOUBT, judge(0.251).state)
        assertEquals(1, judge(0.251).status)
    }

    @Test fun `新通道不编造片段证据`() {
        val v = judge(0.93)
        assertEquals(FilterRouter.MODEL_SOURCE, v.source)
        assertEquals("", v.reason)
        assertEquals(FilterChannel.SYNOPSIS, v.channel)
    }

    @Test fun `简介不足 30 有效字时不跑模型`() {
        var calls = 0
        val s = Mod1Scorer { calls++; 0.99 }
        val v = FilterRouter.judge("某剧", "抗战", s, legacy)
        assertEquals(0, calls)
        assertEquals(1, v.status)
        assertEquals(FilterRouter.STATE_FIT, v.state)
        assertTrue(v.source != FilterRouter.MODEL_SOURCE)
    }

    @Test fun `模型没装时退回旧通道且永不拦停`() {
        val v = judge(0.99, scorer = false)
        assertEquals(1, v.status)
        assertEquals(FilterRouter.STATE_FIT, v.state)
    }

    @Test fun `推理返回 null 时退回旧通道`() {
        // 用一张会在题名上命中的旧模型：退回与不退回，source/fit 是两个完全不同的值
        val model = FilterModel(mapOf("t:某剧" to 2.0), blockThreshold = 1.01)
        val v = FilterRouter.judge("某剧", longSynopsis, Mod1Scorer { null }, model)
        assertEquals("title", v.source)
        assertEquals(1.0 - 1.0 / (1.0 + Math.exp(-2.0)), v.fit, 1e-9)
        assertEquals(1, v.status)
        assertEquals(FilterRouter.STATE_FIT, v.state)
    }

    @Test fun `推理返回 NaN 或越界时按未打分处理且不回退旧通道`() {
        // spec §3.3-3：该次 UNSCORED，不排序不拦停。**不许回落旧通道**——
        // 回落就等于替模型编一个它没给出的答案，何况旧通道还会给这条算出个像样的分
        val model = FilterModel(mapOf("t:某剧" to 2.0), blockThreshold = 1.01)
        listOf(Double.NaN, Double.POSITIVE_INFINITY, -0.1, 1.1).forEach { bad ->
            val v = FilterRouter.judge("某剧", longSynopsis, Mod1Scorer { bad }, model)
            assertEquals("fit=$bad", 1, v.status)
            assertEquals("fit=$bad", FilterRouter.STATE_FIT, v.state)
            assertEquals("fit=$bad", FilterModel.UNSCORED, v.fit, 0.0)
            assertEquals("fit=$bad", FilterChannel.SYNOPSIS, v.channel)
            assertTrue("fit=$bad", v.source.isEmpty())
        }
    }

    @Test fun `旧通道的符合度是 1 减非红置信度，仅作页面解释`() {
        val model = FilterModel(mapOf("t:总裁" to 2.0), blockThreshold = 1.01)
        // 简介不足 30 字 ⇒ 走题名
        val v = FilterRouter.judge("总裁的替身", "", Mod1Scorer { 0.99 }, model)
        val expect = 1.0 - 1.0 / (1.0 + Math.exp(-2.0))
        assertEquals(expect, v.fit, 1e-9)
        assertEquals("总裁", v.reason)
        assertEquals(1, v.status)
    }

    @Test fun `空模型时不挂角标但也不拦`() {
        val v = FilterRouter.judge("总裁的替身", "", null, FilterModel.EMPTY)
        assertEquals(FilterModel.UNSCORED, v.fit, 0.0)
        assertEquals(1, v.status)
    }

    @Test fun `旧通道走简介时 source 是 synopsis`() {
        val m = FilterModel(mapOf("d:谍战" to 2.0), blockThreshold = 1.01)
        val v = FilterRouter.judge("总裁的替身", "谍战".repeat(20), Mod1Scorer { null }, m)
        assertEquals(FilterChannel.SYNOPSIS, v.channel)
        assertEquals("synopsis", v.source)
        assertEquals(1.0 - 1.0 / (1.0 + Math.exp(-2.0)), v.fit, 1e-9)
    }

    @Test fun `旧通道有 d 权重但简介不足时 source 是 title_fallback`() {
        val m = FilterModel(mapOf("d:谍战" to 2.0), blockThreshold = 1.01)
        val v = FilterRouter.judge("总裁的替身", "谍战".repeat(5), Mod1Scorer { null }, m)
        assertEquals(FilterChannel.TITLE, v.channel)
        assertEquals("title_fallback", v.source)
        assertEquals(0.5, v.fit, 1e-9)
    }

    @Test fun `简介恰好 30 个有效字时调用模型`() {
        var calls = 0
        val m = FilterModel(mapOf("d:谍战" to 2.0), blockThreshold = 1.01)
        val v = FilterRouter.judge("总裁的替身", "谍战".repeat(15), Mod1Scorer { calls++; 0.9 }, m)
        assertEquals(1, calls)
        assertEquals(FilterRouter.MODEL_SOURCE, v.source)
    }

    @Test fun `简介 29 个有效字时不调用模型`() {
        var calls = 0
        val m = FilterModel(mapOf("d:谍战" to 2.0), blockThreshold = 1.01)
        val v = FilterRouter.judge("总裁的替身", "谍战".repeat(14) + "谍", Mod1Scorer { calls++; 0.9 }, m)
        assertEquals(0, calls)
        assertTrue(v.source != FilterRouter.MODEL_SOURCE)
    }
}
