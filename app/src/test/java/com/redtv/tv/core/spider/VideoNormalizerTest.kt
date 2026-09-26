package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 红色内容底线分类器——项目最高业务约束，逐条锁死判定链行为
 */
class VideoNormalizerTest {

    // ---- classify：分类判定链 ----

    @Test
    fun `classify 标题命中抗战关键词`() {
        assertEquals("抗战", VideoNormalizer.classify("亮剑", "国产剧", "大陆"))
    }

    @Test
    fun `classify 关键词优先级 抗战先于谍战`() {
        // "红色电波"同时含抗战词(电波)与谍战词(红色电波)，按声明顺序抗战胜出
        assertEquals("抗战", VideoNormalizer.classify("红色电波", "", ""))
    }

    @Test
    fun `classify 来源分类词参与判定`() {
        assertEquals("抗战", VideoNormalizer.classify("山河岁月", "抗战片", "大陆"))
    }

    @Test
    fun `classify 无关键词但来源为战争时兜底抗战`() {
        assertEquals("抗战", VideoNormalizer.classify("山河岁月", "战争", "大陆"))
    }

    @Test
    fun `classify 标题无词时简介强信号兜底`() {
        val desc = "1942年日军对华北发动大扫荡，游击队转入地道战"
        assertEquals("抗战", VideoNormalizer.classify("村口故事", "剧情", "大陆", desc))
    }

    @Test
    fun `classify 简介含言情排除词时不走兜底`() {
        val desc = "一对情侣在都市的甜宠爱情故事"
        assertNull(VideoNormalizer.classify("村口故事", "剧情", "大陆", desc))
    }

    @Test
    fun `classify 黑名单优先于关键词命中`() {
        // "鬼子来了"含抗战词"鬼子"，但属人工判定非红色，永久拒绝
        assertNull(VideoNormalizer.classify("鬼子来了", "剧情", "大陆"))
    }

    @Test
    fun `classify 言情排除词否决命中词`() {
        // "战火中的恋爱"含抗战词"战火"，但命中排除词"恋爱"
        assertNull(VideoNormalizer.classify("战火中的恋爱", "剧情", "大陆"))
    }

    @Test
    fun `classify 境外产地一票否决`() {
        assertNull(VideoNormalizer.classify("中途岛海战", "战争", "美国"))
    }

    @Test
    fun `classify 非红色返回 null`() {
        assertNull(VideoNormalizer.classify("家有儿女", "喜剧", "大陆"))
    }

    @Test
    fun `classify 谍战关键词命中`() {
        assertEquals("谍战", VideoNormalizer.classify("潜伏", "国产剧", "大陆"))
    }

    @Test
    fun `classify 抗美援朝独立命中`() {
        assertEquals("抗美援朝", VideoNormalizer.classify("上甘岭", "电影", "大陆"))
    }

    // ---- normTitle：归一化 ----

    @Test
    fun `normTitle 繁体转简体`() {
        assertEquals("亮剑", VideoNormalizer.normTitle("亮劍"))
    }

    @Test
    fun `normTitle 去空格符号并小写化`() {
        assertEquals("亮剑全集", VideoNormalizer.normTitle("亮 剑【全集】"))
        assertEquals("c9agent", VideoNormalizer.normTitle("C9 Agent"))
    }

    @Test
    fun `normTitle 空白输入返回空串`() {
        assertEquals("", VideoNormalizer.normTitle("   "))
    }

    // ---- dedupKey / cleanYear ----

    @Test
    fun `dedupKey 合法年份参与指纹`() {
        assertEquals("亮剑|2005", VideoNormalizer.dedupKey("亮剑", " 2005 "))
    }

    @Test
    fun `dedupKey 非法年份置空但保留分隔符`() {
        assertEquals("亮剑|", VideoNormalizer.dedupKey("亮剑", "0"))
    }

    @Test
    fun `dedupKey 繁简同题同年指纹一致`() {
        assertEquals(VideoNormalizer.dedupKey("亮剑", "2005"), VideoNormalizer.dedupKey("亮劍", "2005"))
    }

    @Test
    fun `cleanYear 仅四位数字合法`() {
        assertEquals("2005", VideoNormalizer.cleanYear("2005"))
        assertNull(VideoNormalizer.cleanYear("200"))
        assertNull(VideoNormalizer.cleanYear(""))
        assertNull(VideoNormalizer.cleanYear("abcd"))
    }

    // ---- isForeignArea / isBlacklisted ----

    @Test
    fun `isForeignArea 国产产地不误伤`() {
        assertFalse(VideoNormalizer.isForeignArea("中国大陆"))
        assertFalse(VideoNormalizer.isForeignArea("华语"))
        assertFalse(VideoNormalizer.isForeignArea(""))
    }

    @Test
    fun `isForeignArea 境外产地命中`() {
        assertTrue(VideoNormalizer.isForeignArea("美国"))
        assertTrue(VideoNormalizer.isForeignArea("韩国"))
        assertTrue(VideoNormalizer.isForeignArea("日本"))
    }

    @Test
    fun `isBlacklisted 黑名单与繁体归一后判定`() {
        assertTrue(VideoNormalizer.isBlacklisted("鬼子来了"))
        assertFalse(VideoNormalizer.isBlacklisted("亮剑"))
    }
}
