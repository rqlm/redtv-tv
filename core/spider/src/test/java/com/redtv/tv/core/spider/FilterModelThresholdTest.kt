package com.redtv.tv.core.spider

import com.redtv.tv.core.common.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterModelThresholdTest {

    private fun model(threshold: String?): FilterModel {
        val meta = if (threshold == null) "" else "block_threshold=$threshold\n"
        return FilterModel.parse(meta + FilterModel.WEIGHTS_MARKER + "\n")
    }

    @Test
    fun `出厂关闭值原样保留`() {
        val m = model("1.01")
        assertEquals(1.01, m.blockThreshold, 0.0)
        assertFalse(m.blockingEnabled)
    }

    @Test
    fun `合法阈值原样保留`() {
        assertEquals(0.9, model("0.9").blockThreshold, 0.0)
        assertTrue(model("0.9").blockingEnabled)
        assertEquals(1.0, model("1.0").blockThreshold, 0.0)
    }

    @Test
    fun `大于上限回落关闭`() {
        assertEquals(1.01, model("1.2").blockThreshold, 0.0)
        assertEquals(1.01, model("99").blockThreshold, 0.0)
    }

    @Test
    fun `非有限值回落关闭`() {
        assertEquals(1.01, model("NaN").blockThreshold, 0.0)
        assertEquals(1.01, model("Infinity").blockThreshold, 0.0)
    }

    @Test
    fun `负值回落关闭`() {
        assertEquals(1.01, model("-0.1").blockThreshold, 0.0)
    }

    @Test
    fun `分数下界及以下回落关闭`() {
        assertEquals(1.01, model("0.5").blockThreshold, 0.0)
        assertEquals(1.01, model("0.3").blockThreshold, 0.0)
        assertEquals(1.01, model("0").blockThreshold, 0.0)
    }

    @Test
    fun `缺省或非数字回落关闭`() {
        assertEquals(1.01, model(null).blockThreshold, 0.0)
        assertEquals(1.01, model("abc").blockThreshold, 0.0)
    }
}
