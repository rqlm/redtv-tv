package com.redtv.tv.feature.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * 探测编排的三条判据：后缀能定就不探、探测只在预算内最多两次、两次都失败保守按 HLS。
 * 时钟和探针都是注入的——真网络往返留给雷电设备轮，这里量的是"花了多久预算、发了几次"。
 */
class StreamProbeTest {

    /** 假时钟：探针推进它，被测方读它。用类而不是 () -> Long，避免每次读都重建列表 */
    private class FakeTime {
        var now = 0L
        fun advance(ms: Long) { now += ms }
    }

    /** 每次探测耗时 costMs、拿到 contentType 的假探针 */
    private fun reply(t: FakeTime, contentType: String?, costMs: Long = 2_000L): suspend (String) -> String? =
        { _ -> t.advance(costMs); contentType }

    /** 每次探测耗时 costMs、抛网络异常的假探针 */
    private fun failing(t: FakeTime, costMs: Long = 2_000L): suspend (String) -> String? =
        { _ -> t.advance(costMs); throw IOException("timeout") }

    @Test
    fun `后缀命中就一次网络都不发`() = runTest {
        var calls = 0
        val t = FakeTime()
        val probe: suspend (String) -> String? = { _ -> calls++; t.advance(2_000); "application/x-mpegURL" }
        val kind = StreamProbe(probe = probe, clock = { t.now }).kind("https://a.com/x/index.m3u8")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(0, calls)
        assertEquals(0L, kind.probeMs)
        assertEquals(0, kind.attempts)
    }

    @Test
    fun `直连后缀不探测直接定 progressive`() = runTest {
        var calls = 0
        val t = FakeTime()
        val probe: suspend (String) -> String? = { _ -> calls++; null }
        val kind = StreamProbe(probe = probe, clock = { t.now }).kind("https://a.com/x/y.mp4")
        assertEquals(StreamKind.PROGRESSIVE, kind.kind)
        assertEquals(0, calls)
    }

    @Test
    fun `无后缀时探测一次成功就定型`() = runTest {
        val t = FakeTime()
        val kind = StreamProbe(probe = reply(t, "application/vnd.apple.mpegurl"), clock = { t.now })
            .kind("https://play.hhuus.com/play/penlQx5b")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(1, kind.attempts)
        assertEquals(2_000L, kind.probeMs)
    }

    @Test
    fun `无后缀且响应是 mp4 就定 progressive`() = runTest {
        val t = FakeTime()
        val kind = StreamProbe(probe = reply(t, "video/mp4"), clock = { t.now })
            .kind("https://a.com/share/ff5f900bac84c058978c6b16f895131f")
        assertEquals(StreamKind.PROGRESSIVE, kind.kind)
        assertEquals(1, kind.attempts)
    }

    @Test
    fun `无后缀且探针拿不到响应头定 progressive`() = runTest {
        // 200 但响应里没有 Content-Type 头——探针返回 null 走定型分支，不再误入"未获响应头"兜底
        val t = FakeTime()
        val kind = StreamProbe(probe = reply(t, null), clock = { t.now })
            .kind("https://a.com/share/aa5f900bac84c058978c6b16f895131e")
        assertEquals(StreamKind.PROGRESSIVE, kind.kind)
        assertEquals(1, kind.attempts)
        assertEquals(2_000L, kind.probeMs)
    }

    @Test
    fun `瞬时失败还有一次机会`() = runTest {
        var calls = 0
        val t = FakeTime()
        val probe: suspend (String) -> String? = { _ ->
            calls++
            t.advance(500)
            if (calls == 1) throw IOException("connection reset") else "application/x-mpegURL"
        }
        val kind = StreamProbe(probe = probe, clock = { t.now }).kind("https://a.com/share/x")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(2, kind.attempts)
        assertEquals(1_000L, kind.probeMs)
    }

    @Test
    fun `两次都失败保守按 HLS`() = runTest {
        // 与改前同一兜底：猜错最坏是这条线判死换线，比把 m3u8 喂给直连解析器强
        val t = FakeTime()
        val kind = StreamProbe(probe = failing(t), clock = { t.now }).kind("https://a.com/share/x")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(2, kind.attempts)
        assertEquals(4_000L, kind.probeMs)
    }

    @Test
    fun `探测预算花穿就不再重试`() = runTest {
        // 第一次就慢到把 4s 预算吃干，第二次不够 2s 封顶——就此收口，保守按 HLS
        val t = FakeTime()
        val kind = StreamProbe(probe = failing(t, costMs = 4_000L), clock = { t.now })
            .kind("https://a.com/share/x")
        assertEquals(StreamKind.HLS, kind.kind)
        assertEquals(1, kind.attempts)
        assertEquals(4_000L, kind.probeMs)
    }

    @Test
    fun `探测总时长不许超过独立预算`() = runTest {
        // costMs 取 3_900：第二次只差 100ms 就能重试，但按 PROBE_ATTEMPT_MS 算不够一次封顶——必须收口。
        // 这条是预算不变量的钉子：探测再怎么慢也不许把整条线路的预算顺走
        val t = FakeTime()
        val kind = StreamProbe(probe = failing(t, costMs = 3_900L), clock = { t.now })
            .kind("https://a.com/share/x")
        assertEquals(1, kind.attempts)
        assertTrue("探测花了${kind.probeMs}ms，超出独立预算${PlayStartBudget.PROBE_BUDGET_MS}ms",
            kind.probeMs <= PlayStartBudget.PROBE_BUDGET_MS)
    }

    @Test
    fun `探测被取消时不许吞掉取消`() = runBlocking {
        // 退出播放页/换线时协程取消：这一条必须真传播，否则"可取消"是假的。
        // 用 runBlocking 而不是 runTest——runTest 里让测试协程本身抛取消会被框架当成"测试被取消"，判不出红绿
        var propagated: CancellationException? = null
        try {
            StreamProbe(
                probe = { _: String -> throw CancellationException("probe-cancelled") },
                clock = { 0L }
            ).kind("https://a.com/share/x")
        } catch (e: CancellationException) {
            propagated = e
        }
        assertNotNull("取消被 StreamProbe 吞掉了", propagated)
        assertEquals("probe-cancelled", propagated!!.message)
    }
}
