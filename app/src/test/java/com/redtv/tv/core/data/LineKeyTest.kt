package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineKeyTest {

    @Test
    fun `有名线路 format 与 parse 往返一致`() {
        val key = LineKey.format(2, "qq线路")
        assertEquals("2#qq线路", key)
        assertEquals(2L to "qq线路", LineKey.parse(key))
    }

    @Test
    fun `NULL 线路名编码为空段并可还原`() {
        val key = LineKey.format(3, null)
        assertEquals("3#", key)
        assertEquals(3L to null, LineKey.parse(key))
    }

    @Test
    fun `线路名含分隔符时只切一刀`() {
        val key = LineKey.format(1, "a#b")
        assertEquals(1L to "a#b", LineKey.parse(key))
    }

    @Test
    fun `旧版插值写下的 null 字面量还原成 NULL`() {
        assertEquals(5L to null, LineKey.parse("5#null"))
    }

    @Test
    fun `畸形 key 解析为 null`() {
        assertNull(LineKey.parse("garbage"))
        assertNull(LineKey.parse("abc#ff"))
        assertNull(LineKey.parse("#ff"))
    }

    @Test
    fun `matches 对 NULL 线路名成立，对别的站点或别的名不成立`() {
        assertTrue(LineKey.matches(LineKey.format(3, null), 3, null))
        assertTrue(LineKey.matches("1#ff", 1, "ff"))
        assertFalse(LineKey.matches("1#ff", 2, "ff"))
        assertFalse(LineKey.matches("1#ff", 1, "qq"))
        assertFalse(LineKey.matches("1#ff", 1, null))
    }
}
