package com.redtv.tv.core.spider

import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 特征域：`of` 只吃**归一化后的标题**，切成 2~4 字的连续片段，无前缀（旧模型的哨兵口径）；
 * 新模型的"简介通道"走 [FilterFeatures.synopsisFeatures]，片段统一带 `d:` 前缀，
 * 与 `of` 的取值域互不重叠。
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

    // ---- 双通道（MOD-1B）：题名带 `t:`，简介带 `d:` ----

    @Test
    fun `题名通道的片段一律带 t 前缀`() {
        assertEquals(setOf("t:长征"), FilterFeatures.titleFeatures("《长征》"))
    }

    @Test
    fun `简介通道去掉 HTML 与实体后按字母表切段`() {
        val s = FilterFeatures.synopsisFeatures(
            "长征",
            "&quot;红军&quot;长征<em>1934</em>年出发&amp;胜利"
        )
        assertTrue("真实内容要留下", s.features.contains("d:红军"))
        assertFalse("HTML 标签不许变成片段", s.features.any { it.contains("<") || it.contains("em") })
        assertFalse("实体名不许变成片段", s.features.any { it.contains("quot") || it.contains("amp") })
        // synopsisFeatures 在计有效字数之前已剥掉片名："长征"不在计数里，剩 红军(2)+1934年出发(7)+胜利(2)=11
        assertEquals("红军1934年出发胜利".length, s.effectiveChars)
    }

    @Test
    fun `简介只复述片名时不产生任何证据`() {
        val s = FilterFeatures.synopsisFeatures("面具", "面具（2002）")
        assertTrue("剥掉片名与年份后没有有效字符：${s.features}", s.features.isEmpty())
        assertEquals(0, s.effectiveChars)
    }

    @Test
    fun `简介先截前 200 字再提取`() {
        val long = "红".repeat(300)
        val s = FilterFeatures.synopsisFeatures("长征", long)
        assertEquals(200, s.effectiveChars)
        assertTrue(s.features.all { it.length in 4..6 })   // "d:" + 2~4 字
    }

    @Test
    fun `同名字不同年份的简介不会把片名当证据`() {
        val a = FilterFeatures.synopsisFeatures("面具", "面具 2002 年的故事：谍战风云")
        assertFalse("片名不许成为证据：${a.features}", a.features.any { it == "d:面具" })
        assertTrue(a.features.contains("d:谍战"))
    }

    // ---- 修复轮 1：实体兜底、双层编码、尾随空白 ----

    @Test
    fun `双层编码的 HTML 标签还原后必被再次剥掉`() {
        val s = FilterFeatures.synopsisFeatures("长征", "&lt;em&gt;红军&lt;/em&gt;长征")
        assertTrue("真实内容要留下：${s.features}", s.features.contains("d:红军"))
        assertFalse("双层编码标签不许变成片段：${s.features}", s.features.any { it.contains("em") })
    }

    @Test
    fun `未知命名实体被替换成空格而非特征`() {
        val s = FilterFeatures.synopsisFeatures("长征", "红军&mdash;长征")
        assertTrue("真实内容要留下：${s.features}", s.features.contains("d:红军"))
        assertFalse(
            "未知实体名不许泄漏：${s.features}",
            s.features.any { f -> f.removePrefix(FilterFeatures.DESC_PREFIX).any { it in 'a'..'z' || it in 'A'..'Z' } }
        )
    }

    @Test
    fun `ASCII 数字实体还原后参与出特征`() {
        val s = FilterFeatures.synopsisFeatures("长征", "红军&#65;队")
        assertTrue("还原出的 A 应进入片段：${s.features}", s.features.contains("d:军A"))
        assertFalse("实体源码不许泄漏：${s.features}", s.features.any { it.contains("65") })
        assertEquals(4, s.effectiveChars)
    }

    @Test
    fun `汉字数字实体还原后参与出特征`() {
        val s = FilterFeatures.synopsisFeatures("长征", "红军&#20013;央")
        assertTrue("还原出的 中 应进入片段：${s.features}", s.features.contains("d:红军"))
        assertFalse("实体源码不许泄漏：${s.features}", s.features.any { it.contains("20013") })
        assertEquals("红军中央".length, s.effectiveChars)
    }

    @Test
    fun `码点 0 的数字实体当作分隔符不粘连两侧`() {
        val s = FilterFeatures.synopsisFeatures("长征", "红&#0;军")
        assertFalse("非法码点必须断开两侧：${s.features}", s.features.contains("d:红军"))
        assertTrue("单字段不出片段：${s.features}", s.features.isEmpty())
        assertEquals(2, s.effectiveChars)
    }

    @Test
    fun `十六进制与超范围实体不许泄漏字母数字`() {
        val s = FilterFeatures.synopsisFeatures("长征", "红军&#x1F600;长征")
        assertTrue("真实内容要留下：${s.features}", s.features.contains("d:红军"))
        assertFalse(
            "实体源码不许泄漏：${s.features}",
            s.features.any { f -> f.removePrefix(FilterFeatures.DESC_PREFIX).any { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' } }
        )
        assertEquals(2, s.effectiveChars)
    }

    @Test
    fun `尾随空白不影响结尾年份被剥掉`() {
        val s = FilterFeatures.synopsisFeatures("面具", "面具（2002） ")
        assertTrue("尾随空白后年份仍须被剥掉：${s.features}", s.features.isEmpty())
        assertEquals(0, s.effectiveChars)
    }

    @Test
    fun `空简介不出特征也不计字`() {
        val s = FilterFeatures.synopsisFeatures("长征", "")
        assertTrue(s.features.isEmpty())
        assertEquals(0, s.effectiveChars)
    }

    /** 特征字母表：汉字 U+4E00–U+9FFF ∪ ASCII 数字 ∪ ASCII 字母（训练与推理共用的这条接缝的契约） */
    private fun isFeatureAlphabet(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z'
}
