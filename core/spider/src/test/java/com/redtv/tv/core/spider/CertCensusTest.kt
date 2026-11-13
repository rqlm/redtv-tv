package com.redtv.tv.core.spider

import android.content.Context
import android.content.SharedPreferences
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.HostLineRow
import com.redtv.tv.core.data.local.PlayLineDao
import com.redtv.tv.core.data.local.PlayLineEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CertCensusTest {

    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val dao = mockk<PlayLineDao>(relaxed = true)
    private val database = mockk<AppDatabase>()

    private var stored: MutableSet<String> = mutableSetOf()
    private var nowMs = 1_000_000_000L

    @Before
    fun setUp() {
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { prefs.getStringSet(any(), any()) } answers { stored }
        every { prefs.edit() } returns editor
        every { editor.putStringSet(any(), any()) } answers {
            @Suppress("UNCHECKED_CAST")
            stored = LinkedHashSet(secondArg<Set<String>>())
            editor
        }
        every { editor.apply() } returns Unit

        every { database.playLineDao() } returns dao
        coEvery { dao.getHttpsHosts() } returns emptyList()
        coEvery { dao.setWeightByUrlPrefix(any(), any(), any()) } returns 1
        coEvery { dao.clearCertWeightByUrlPrefix(any(), any(), any()) } returns 1
    }

    private fun census(
        probe: (String) -> Unit = {},
        online: Boolean = true,
        pause: suspend (Long) -> Unit = {},
    ) = CertCensus(
        context = context,
        database = { database },
        probe = probe,
        clock = { nowMs },
        pause = pause,
        online = { online },
    )

    private fun certFailure(): Exception =
        SSLHandshakeException("handshake").also {
            it.initCause(CertPathValidatorException("Trust anchor for certification path not found."))
        }

    @Test
    fun `离线不探测也不读写缓存`() = runTest {
        var probed = 0
        census(online = false, probe = { probed++ }).runInSegment { false }

        assertEquals(0, probed)
        coVerify(exactly = 0) { dao.getHttpsHosts() }
        assertTrue(stored.isEmpty())
    }

    @Test
    fun `证书不可信按主机整段降权并落缓存`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            listOf(HostLineRow("play.hhuus.com", "https://play.hhuus.com/x.m3u8", 10))

        census(probe = { throw certFailure() }).runInSegment { false }

        coVerify { dao.setWeightByUrlPrefix("https://play.hhuus.com", PlayLineEntity.CERT_WEIGHT, any()) }
        coVerify(exactly = 0) { dao.clearCertWeightByUrlPrefix(any(), any(), any()) }
        assertTrue(stored.single().startsWith("play.hhuus.com|UNTRUSTED|"))
    }

    @Test
    fun `连接被重置只记未知态不动库`() = runTest {
        coEvery { dao.getHttpsHosts() } returns listOf(HostLineRow("v.x.com", "https://v.x.com/x.m3u8", 3))

        census(probe = { throw SSLHandshakeException("SSL handshake aborted: Connection reset by peer") })
            .runInSegment { false }

        coVerify(exactly = 0) { dao.setWeightByUrlPrefix(any(), any(), any()) }
        coVerify(exactly = 0) { dao.clearCertWeightByUrlPrefix(any(), any(), any()) }
        assertTrue(stored.single().startsWith("v.x.com|UNKNOWN|"))
    }

    @Test
    fun `主机恢复可信时只回滚哨兵`() = runTest {
        stored = mutableSetOf("v.x.com|UNTRUSTED|${nowMs - 25L * 3600_000}")
        coEvery { dao.getHttpsHosts() } returns listOf(HostLineRow("v.x.com", "https://v.x.com/x", 3))

        census().runInSegment { false }

        coVerify { dao.clearCertWeightByUrlPrefix("https://v.x.com", PlayLineEntity.CERT_WEIGHT, any()) }
        assertEquals("TRUSTED", stored.single().split('|')[1])
    }

    @Test
    fun `新鲜缓存跳过网络`() = runTest {
        stored = mutableSetOf("v.x.com|TRUSTED|$nowMs")
        coEvery { dao.getHttpsHosts() } returns listOf(HostLineRow("v.x.com", "https://v.x.com/x", 3))
        var probed = 0

        census(probe = { probed++ }).runInSegment { false }

        assertEquals(0, probed)
        coVerify(exactly = 0) { dao.setWeightByUrlPrefix(any(), any(), any()) }
    }

    @Test
    fun `每段最多探十二台`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            (1..20).map { HostLineRow("h$it.com", "https://h$it.com/x", 1) }
        var probed = 0

        census(probe = { probed++ }).runInSegment { false }

        assertEquals(CertCensus.MAX_HOSTS_PER_SEGMENT, probed)
    }

    @Test
    fun `普查用时封顶三十秒`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            (1..20).map { HostLineRow("h$it.com", "https://h$it.com/x", 1) }
        var probed = 0

        census(probe = { probed++ }, pause = { nowMs += 31_000 }).runInSegment { false }

        assertEquals(1, probed)
    }

    @Test
    fun `段预算耗尽时一台都不探`() = runTest {
        coEvery { dao.getHttpsHosts() } returns
            listOf(HostLineRow("a.com", "https://a.com/x", 1), HostLineRow("b.com", "https://b.com/x", 1))
        var probed = 0

        census(probe = { probed++ }).runInSegment { true }

        assertEquals(0, probed)
    }

    @Test
    fun `缓存里的不可信主机每段先应用`() = runTest {
        stored = mutableSetOf("bad.com|UNTRUSTED|$nowMs")

        census().runInSegment { false }

        coVerify { dao.setWeightByUrlPrefix("https://bad.com", PlayLineEntity.CERT_WEIGHT, any()) }
    }

    @Test
    fun `读主机列表失败不把异常抛给采集`() = runTest {
        coEvery { dao.getHttpsHosts() } throws IOException("db down")

        census().runInSegment { false }   // 不抛即通过
    }

    @Test
    fun `weightFor 按缓存给新线路定权`() {
        stored = mutableSetOf("bad.com|UNTRUSTED|$nowMs")
        val c = census()

        assertEquals(PlayLineEntity.CERT_WEIGHT, c.weightFor("https://bad.com/1.m3u8"))
        assertEquals(0, c.weightFor("https://good.com/1.m3u8"))
        assertEquals(0, c.weightFor("http://bad.com/1.m3u8"))
        assertEquals(0, c.weightFor("not-a-url"))
    }
}
