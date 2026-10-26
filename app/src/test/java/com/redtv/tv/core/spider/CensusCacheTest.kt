package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CensusCacheTest {

    private val now = 1_000_000_000L

    @Test
    fun `编码解析往返`() {
        val records = mapOf(
            "play.hhuus.com" to CertCensus.Record(CertCensus.Verdict.UNTRUSTED, now),
            "v.x.com" to CertCensus.Record(CertCensus.Verdict.TRUSTED, now - 5),
        )
        assertEquals(records, CensusCache.decode(CensusCache.encode(records)))
    }

    @Test
    fun `主机统一小写`() {
        val decoded = CensusCache.decode(setOf("PLAY.HHUUS.COM|UNTRUSTED|123"))
        assertTrue(decoded.containsKey("play.hhuus.com"))
    }

    @Test
    fun `坏条目被丢弃而不是整份作废`() {
        val decoded = CensusCache.decode(
            setOf(
                "good.com|TRUSTED|$now",
                "缺字段.com",
                "bad.com|MAYBE|$now",
                "time.com|TRUSTED|not-a-number",
                "|TRUSTED|$now",
            )
        )
        assertEquals(setOf("good.com"), decoded.keys)
    }

    @Test
    fun `空缓存解析为空表`() {
        assertTrue(CensusCache.decode(null).isEmpty())
        assertTrue(CensusCache.decode(emptySet()).isEmpty())
    }

    @Test
    fun `三种 verdict 的 TTL 边界`() {
        val trusted = CertCensus.Record(CertCensus.Verdict.TRUSTED, now)
        assertTrue(CensusCache.isFresh(trusted, now + 7L * 24 * 3600_000 - 1))
        assertFalse(CensusCache.isFresh(trusted, now + 7L * 24 * 3600_000))

        val untrusted = CertCensus.Record(CertCensus.Verdict.UNTRUSTED, now)
        assertTrue(CensusCache.isFresh(untrusted, now + 24L * 3600_000 - 1))
        assertFalse(CensusCache.isFresh(untrusted, now + 24L * 3600_000))

        val unknown = CertCensus.Record(CertCensus.Verdict.UNKNOWN, now)
        assertTrue(CensusCache.isFresh(unknown, now + 3600_000 - 1))
        assertFalse(CensusCache.isFresh(unknown, now + 3600_000))
    }

    @Test
    fun `过期记录仍能读回`() {
        val decoded = CensusCache.decode(setOf("bad.com|UNTRUSTED|1"))
        assertEquals(CertCensus.Verdict.UNTRUSTED, decoded.getValue("bad.com").verdict)
        assertFalse(CensusCache.isFresh(decoded.getValue("bad.com"), now))
    }

    @Test
    fun `httpsHost 只认 https 且统一小写`() {
        assertEquals("play.hhuus.com", httpsHost("https://play.hhuus.com/play/x/index.m3u8"))
        assertEquals("play.hhuus.com", httpsHost("HTTPS://PLAY.HHUUS.COM:443/x"))
        assertNull(httpsHost("http://play.hhuus.com/x"))
        assertNull(httpsHost("not-a-url"))
        assertNull(httpsHost(""))
    }
}
