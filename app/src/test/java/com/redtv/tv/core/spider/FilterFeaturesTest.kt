package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 特征域：模型唯一能看的只有**归一化后的标题**，切成 2~4 字的连续片段。
 * 简介一律不进（spec 约束①：正负两侧简介可得率 99% vs 0%，任何简介特征学到的第一条
 * 权重都是"有简介=红、没简介=非红"这个数据结构假象）。
 */
class FilterFeaturesTest {

    @Test
    fun `二字标题只出得到一个特征`() {
        assertEquals(setOf("长征"), FilterFeatures.of("长征"))
    }

    @Test
    fun `三字标题出两个二字片段加一个三字片段`() {
        assertEquals(setOf("长征", "征集", "长征集"), FilterFeatures.of("长征集"))
    }

    @Test
    fun `重复片段只计一次`() {
        assertEquals(setOf("血战", "战血", "血战血", "战血战", "血战血战"), FilterFeatures.of("血战血战"))
    }

    @Test
    fun `不足二字与空串都不出特征`() {
        assertTrue(FilterFeatures.of("").isEmpty())
        assertTrue(FilterFeatures.of("红").isEmpty())
    }

    @Test
    fun `最长片段封顶四字`() {
        val f = FilterFeatures.of("一二三四五")
        assertTrue(f.contains("一二三四"))
        assertTrue(f.none { it.length > 4 })
    }

    /** 与推理侧同一把尺：特征落在 normTitle 之后，标点与书名号不该出现在任何片段里 */
    @Test
    fun `接在归一化后面时不含标点`() {
        val f = FilterFeatures.of(VideoNormalizer.normTitle("《长津湖之水门桥 2022》"))
        assertTrue(f.isNotEmpty())
        assertTrue(f.none { seg -> seg.any { c -> "《》 ()、，。!！?？-".contains(c) } })
    }
}
