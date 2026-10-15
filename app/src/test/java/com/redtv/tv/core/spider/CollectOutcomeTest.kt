package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectOutcomeTest {

    private fun ok(name: String, scanned: Int = 30) = SiteOutcome(name = name, scanned = scanned)

    private fun dead(name: String) = SiteOutcome(
        name = name,
        failures = listOf(SiteFailure.Unreachable("连接超时"))
    )

    @Test
    fun `五个源挂了三个判成部分失败而不是全成功`() {
        val sites = listOf(ok("火狐"), ok("天堂"), dead("百度"), dead("量子"), dead("至臻"))
        assertEquals(CollectVerdict.PARTIAL, CollectOutcome.verdict(sites))
    }

    @Test
    fun `全部源都没跑通才算全失败`() {
        val sites = listOf(dead("百度"), dead("量子"))
        assertEquals(CollectVerdict.ALL_FAILED, CollectOutcome.verdict(sites))
    }

    @Test
    fun `没有失败源才是全成功`() {
        assertEquals(CollectVerdict.ALL_OK, CollectOutcome.verdict(listOf(ok("火狐"), ok("天堂"))))
    }

    @Test
    fun `一个源都没配判成无源`() {
        assertEquals(CollectVerdict.NO_SOURCE, CollectOutcome.verdict(emptyList()))
    }

    @Test
    fun `某个分类中断过的源不算跑通但也不等于整源没采到`() {
        val interrupted = SiteOutcome(
            name = "火狐",
            scanned = 12,
            failures = listOf(SiteFailure.Interrupted(typeId = 2, page = 7, reason = "HTTP 503"))
        )
        // 另一个源好着：整轮是部分失败，不是全失败——全失败才会去触发重试，判错方向就漏采
        assertEquals(CollectVerdict.PARTIAL, CollectOutcome.verdict(listOf(interrupted, ok("天堂"))))
        assertFalse(interrupted.dead)
        assertTrue(interrupted.failed)
    }

    @Test
    fun `分类表拉不到才是整源没跑通`() {
        assertTrue(dead("百度").dead)
        assertTrue(SiteOutcome("新源", failures = listOf(SiteFailure.BadAddress("非 https"))).dead)
    }

    @Test
    fun `全绿时不产出结论行`() {
        assertNull(CollectOutcome.summary(listOf(ok("火狐"), ok("天堂"))))
    }

    @Test
    fun `结论行点名失败源与原因但不带地址`() {
        val line = CollectOutcome.summary(
            listOf(
                ok("火狐"),
                SiteOutcome("百度", failures = listOf(SiteFailure.Unreachable("java.net.UnknownHostException: api.apibdzy.com")))
            )
        )
        assertTrue(line.orEmpty().contains("百度"))
        assertTrue(line.orEmpty().contains("分类表拉不到"))
        // 源名之外的细节留给日志，结论行不能长成一条可直接复用的请求
        assertFalse(line.orEmpty().contains("http"))
    }

    @Test
    fun `触顶与页数未知的源被算作未采完`() {
        val capped = SiteOutcome("天堂", scanned = 500, stoppedAtPage = 200)
        val unknown = SiteOutcome("量子", scanned = 20, pageCountUnknown = true)
        assertEquals(
            listOf(capped, unknown),
            CollectOutcome.truncated(listOf(ok("火狐"), capped, unknown))
        )
        // 没失败但没采完：照样要有结论行，"静默漏页"就是这条要堵的
        assertTrue(CollectOutcome.summary(listOf(ok("火狐"), capped)).orEmpty().contains("未采完"))
    }

    /**
     * 超配额照收是"模型坏了但配额兜住"的唯一痕迹，必须在完成提示里报出来。
     * 0 条时返回 null 而不是"照收 0 条"——沿用本文件既定的口径：全绿的轮次不许往日志里刷噪声。
     */
    @Test
    fun `超配额照收有数才报一句`() {
        assertNull(CollectOutcome.quotaNote(0))
        assertEquals("本轮拦停配额用满，超配额照收 3 条", CollectOutcome.quotaNote(3))
    }
}
