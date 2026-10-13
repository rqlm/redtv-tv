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

    /**
     * 与推理侧同一把尺：特征落在 normTitle 之后，任何片段只许含特征字母表里的字符
     * ——汉字（U+4E00–U+9FFF）、ASCII 数字、ASCII 字母。
     *
     * 钉的是 Task-1↔Task-3 这条接缝的契约（训练侧与盒子必须对同一套字母表达成一致），
     * 不是手抄的 15 个标点黑名单：字母表之外的任何东西都会被判红，normTitle 该剥的只要没剥干净就现形。
     */
    @Test
    fun `接在归一化后面时不含标点`() {
        val f = FilterFeatures.of(VideoNormalizer.normTitle("《长津湖之水门桥 2022》"))
        assertTrue(f.isNotEmpty())
        assertTrue(f.none { seg -> seg.any { c -> !isFeatureAlphabet(c) } })
    }

    /**
     * 加固用例：喂进 normTitle 真会剥、但旧的 15 字黑名单从没列过的标点
     * （间隔号 ·、全角括号（）、方头括号【】），外加 normTitle 不剥、只小写化的 ASCII 字母数字
     * （"4K修复"里的 4/K）。归一化后必须仍是纯字母表——证明守卫钉的是契约而非猜测，
     * 且字母表的「ASCII 字母」这一支不是空断言。
     */
    @Test
    fun `归一化剥掉真实标点表后只剩字母表`() {
        val f = FilterFeatures.of(VideoNormalizer.normTitle("《长津湖·水门桥【4K修复】版（2022）》"))
        assertTrue(f.isNotEmpty())
        assertTrue(f.none { seg -> seg.any { c -> !isFeatureAlphabet(c) } })
    }

    /** 特征字母表：汉字 U+4E00–U+9FFF ∪ ASCII 数字 ∪ ASCII 字母（训练与推理共用的这条接缝的契约） */
    private fun isFeatureAlphabet(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'
}
