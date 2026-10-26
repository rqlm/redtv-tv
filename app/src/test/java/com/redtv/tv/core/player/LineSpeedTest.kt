package com.redtv.tv.core.player

import com.redtv.tv.core.data.LineCandidateDto
import com.redtv.tv.core.util.HttpClient
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkAll
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 测速判据（SPEED-1）。取字节的部分靠真机取证，这里只锁"谁算快、名次怎么变成 weight"，
 * 因为这两件事一旦错了，用户看到的就是"明明卡成幻灯片却被标成最流畅"。
 */
class LineSpeedTest {

    @Before
    fun setUp() {
        mockkObject(HttpClient)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun sample(key: String, bytes: Long, elapsedMs: Long) = SpeedSample(key, bytes, elapsedMs)

    private fun stubSpeedResponse(bytes: ByteArray, contentType: String) {
        every { HttpClient.speedGet(any()) } answers {
            Response.Builder()
                .request(Request.Builder().url("https://stub.local").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("stub")
                .body(bytes.toResponseBody(contentType.toMediaType()))
                .build()
        }
    }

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

    /**
     * 多码率线路要先读主表、再读子表才能拿到分片地址。若计时从解析之前起算，这两次连接的
     * 耗时会被算进"下载用时"，同码率的线路解析层数不同，速率就被系统性压低。
     */
    @Test
    fun `解析地址在计时开始之前完成`() {
        stubSpeedResponse(ByteArray(2048), "video/mp2t")
        val events = mutableListOf<String>()
        val measured = LineSpeedTester().measureOne(
            candidate = LineCandidateDto("line", "https://v.x.com/index.m3u8"),
            clock = { events += "clock"; events.size * 1_000_000L },
            resolveSource = { events += "resolve"; "https://v.x.com/seg.ts" }
        )

        assertTrue("解析必须发生在第一次取表之前", events.indexOf("resolve") < events.indexOf("clock"))
        assertEquals(2048L, measured.bytes)
    }

    @Test
    fun `解析失败按零字节零耗时计`() {
        var now = 0L
        val measured = LineSpeedTester().measureOne(
            candidate = LineCandidateDto("broken", "not-a-url"),
            clock = { now += 1_000_000; now },
            resolveSource = { error("解析失败") }
        )

        assertEquals(0L, measured.bytes)
        assertEquals(0L, measured.elapsedMs)
    }

    /** WAF 拦截页是 200 + text/html：字节再多也不是流，不能当吞吐算 */
    @Test
    fun `HTML 响应按零字节计`() {
        stubSpeedResponse("<html><body>blocked</body></html>".toByteArray(), "text/html; charset=utf-8")
        val measured = LineSpeedTester().measureOne(
            candidate = LineCandidateDto("waf", "https://v.x.com/seg.ts"),
            resolveSource = { it }
        )

        assertEquals(0L, measured.bytes)
    }

    @Test
    fun `非 HTML 响应正常计字节`() {
        stubSpeedResponse(ByteArray(4096) { 1 }, "video/mp2t")
        val measured = LineSpeedTester().measureOne(
            candidate = LineCandidateDto("ok", "https://v.x.com/seg.ts"),
            resolveSource = { it }
        )

        assertEquals(4096L, measured.bytes)
    }
}
