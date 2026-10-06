package com.redtv.tv.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ByteFormatTest {

    @Test
    fun `字节数不带小数`() {
        assertEquals("0 B", ByteFormat.human(0))
        assertEquals("999 B", ByteFormat.human(999))
        assertEquals("1023 B", ByteFormat.human(1023))
    }

    @Test
    fun `负数当成零处理`() {
        assertEquals("0 B", ByteFormat.human(-5))
    }

    @Test
    fun `整倍数不带点零`() {
        assertEquals("1 KB", ByteFormat.human(1024))
        assertEquals("2 MB", ByteFormat.human(2 * 1024 * 1024))
        assertEquals("1 GB", ByteFormat.human(1024L * 1024 * 1024))
    }

    @Test
    fun `非整倍数留一位小数`() {
        assertEquals("1.5 KB", ByteFormat.human(1536))
        assertEquals("1.5 MB", ByteFormat.human(1024 * 1024 + 512 * 1024))
    }

    @Test
    fun `边界值按更小单位取整`() {
        // 1023.96 KB 四舍五入会显示成 "1024.0 KB" → 被裁成 "1024 KB"，看着像没进位；
        // 但单位切换发生在 1 MB，这条只钉住"不到 1 MB 就说 KB"的口径
        assertEquals("1023.9 KB", ByteFormat.human(1024 * 1024 - 100))
    }

    @Test
    fun `片库常见量级用 MB 不用 KB`() {
        assertEquals("61.9 MB", ByteFormat.human(64_924_206))
    }
}
