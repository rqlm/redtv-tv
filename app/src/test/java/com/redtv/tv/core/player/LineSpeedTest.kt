package com.redtv.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 测速判据（SPEED-1）。取字节的部分靠真机取证，这里只锁"谁算快、名次怎么变成 weight"，
 * 因为这两件事一旦错了，用户看到的就是"明明卡成幻灯片却被标成最流畅"。
 */
class LineSpeedTest {

    private fun sample(key: String, bytes: Long, elapsedMs: Long) = SpeedSample(key, bytes, elapsedMs)

    @Test
    fun `同样用时拉得多的排前面`() {
        val ranked = LineSpeed.rank(
            listOf(sample("slow", 40 * 1024, 1000), sample("fast", 200 * 1024, 1000))
        )
        assertEquals(listOf("fast", "slow"), ranked.map { it.lineKey })
    }

    @Test
    fun `拉满同样字节，用时短的排前面`() {
        val ranked = LineSpeed.rank(
            listOf(sample("cdn远", LineSpeed.MAX_BYTES, 2500), sample("cdn近", LineSpeed.MAX_BYTES, 300))
        )
        assertEquals(listOf("cdn近", "cdn远"), ranked.map { it.lineKey })
    }

    /** 3 秒只挤出几 KB 的线路，字节数可能反而比"快速失败"的多——必须按速率而不是按总量排 */
    @Test
    fun `慢滴流不会因为总字节多而胜出`() {
        val ranked = LineSpeed.rank(
            listOf(sample("滴流", 30 * 1024, 3000), sample("秒挂", 1024, 50))
        )
        assertEquals(listOf("秒挂", "滴流"), ranked.map { it.lineKey })
    }

    /** 一个字节没拉到 = 连不上。它算出来的"速率"是 0，但更要紧的是不许把 0 用时当成无穷快 */
    @Test
    fun `零字节的死线一律垫底，哪怕用时为零`() {
        val ranked = LineSpeed.rank(
            listOf(
                sample("死线", 0, 0),
                sample("很慢", 2 * 1024, 2900),
                sample("很快", LineSpeed.MAX_BYTES, 400)
            )
        )
        assertEquals(listOf("很快", "很慢", "死线"), ranked.map { it.lineKey })
    }

    @Test
    fun `elapsedMs 为零时不算速度，不炸也不出现除零`() {
        assertEquals(0L, sample("k", 100, 0).bytesPerSec)
    }

    @Test
    fun `名次换算权重：最快一条最高，依次递减，死线压到所有活线路之下`() {
        val ranked = LineSpeed.rank(
            listOf(
                sample("a", 0, 1000),
                sample("b", LineSpeed.MAX_BYTES, 500),
                sample("c", LineSpeed.MAX_BYTES, 1000),
                sample("d", LineSpeed.MAX_BYTES, 1500)
            )
        )
        val weights = LineSpeed.weights(ranked)
        assertEquals(100, weights["b"])
        assertEquals(90, weights["c"])
        assertEquals(80, weights["d"])
        assertEquals(-50, weights["a"])
        assertTrue("死线必须低于任何活线路", weights.getValue("a") < weights.getValue("d"))
    }

    /** 线路很多时权重不能穿到死线以下，否则名次 11 的活线路会被排到连不上网的后面 */
    @Test
    fun `名次再靠后也不会掉到死线以下`() {
        val many = (1..15).map { sample("line$it", LineSpeed.MAX_BYTES, 500L + it) }
        val weights = LineSpeed.weights(LineSpeed.rank(many))
        assertTrue(weights.values.all { it >= 10 })
        assertTrue(weights.getValue("line15") > LineSpeed.DEAD_WEIGHT)
    }

    @Test
    fun `空样本不炸`() {
        assertTrue(LineSpeed.rank(emptyList()).isEmpty())
        assertTrue(LineSpeed.weights(emptyList()).isEmpty())
    }
}
