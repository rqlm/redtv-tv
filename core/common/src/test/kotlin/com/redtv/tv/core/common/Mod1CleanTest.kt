package com.redtv.tv.core.common

import com.redtv.tv.core.common.FilterFeatures
import org.junit.Assert.assertEquals
import org.junit.Test

class Mod1CleanTest {

    @Test fun `384 档不做剥片名，前缀原样保留`() {
        val raw = "本剧讲述" + "抗战".repeat(200) + "（2019）"
        val c = FilterFeatures.clean("抗战", raw, 384, stripTitle = false)
        assertEquals(384, c.text.length)
        assertEquals(true, c.text.startsWith("本剧讲述"))
        assertEquals(380, c.text.count { it == '抗' || it == '战' })
        assertEquals(384, c.effectiveChars)
    }

    @Test fun `200 档仍然剥片名并删结尾年份`() {
        val raw = "《亮剑》是一部抗战剧（2005）"
        val c = FilterFeatures.clean("亮剑", raw, 200, stripTitle = true)
        assertEquals(false, c.text.contains("亮剑"))
        assertEquals(false, c.text.contains("2005"))
    }

    @Test fun `实体与 HTML 的处理顺序与旧实现一致`() {
        val raw = "<p>A&amp;B&nbsp;&#65;&hellip;</p>"
        val c = FilterFeatures.clean("", raw, 384, stripTitle = false)
        assertEquals("A&B A", c.text)
    }

    @Test fun `有效字数只数中日韩汉字、数字、英文字母`() {
        val c = FilterFeatures.clean("", "抗战 1937，abc！", 384, stripTitle = false)
        assertEquals(2 + 4 + 3, c.effectiveChars)
    }

    @Test fun `旧 synopsisFeatures 的片段集合与有效字数走同一条清洗`() {
        val title = "亮剑"
        val raw = "《亮剑》李云龙率部抗击日军（2005）"
        val syn = FilterFeatures.synopsisFeatures(title, raw)
        val cleaned = FilterFeatures.clean(title, raw, FilterFeatures.DESC_MAX_CHARS, stripTitle = true)
        assertEquals(cleaned.effectiveChars, syn.effectiveChars)
        assertEquals(true, syn.features.all { it.startsWith(FilterFeatures.DESC_PREFIX) })
    }
}
