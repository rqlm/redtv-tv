package com.redtv.tv.core.util

import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 证书失败判据。正负样本取自设备原始 logcat：
 * 正例是 CertPathValidatorException 的 cause 链，负例是 TLS 握手被重置——后者绝不能降权。
 */
class CertTrustTest {

    private fun handshake(message: String, cause: Throwable? = null) =
        SSLHandshakeException(message).also { if (cause != null) it.initCause(cause) }

    @Test
    fun `设备原始正例 cause 链判为证书不可信`() {
        val leaf = CertPathValidatorException("Trust anchor for certification path not found.")
        val mid = CertificateException("java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.", leaf)
        val top = handshake("java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.", mid)

        assertTrue(CertTrust.isTrustFailure(top))
    }

    @Test
    fun `PKIX 文案判为证书不可信`() {
        assertTrue(
            CertTrust.isTrustFailure(
                handshake("PKIX path building failed: unable to find valid certification path to requested target")
            )
        )
    }

    @Test
    fun `SSLPeerUnverified 判为证书不可信`() {
        assertTrue(CertTrust.isTrustFailure(SSLPeerUnverifiedException("peer not authenticated")))
    }

    @Test
    fun `设备原始负例 connection reset 不是证书问题`() {
        val e = handshake(
            "SSL handshake aborted: ssl=0x76a1b0c8: I/O error during system call, Connection reset by peer"
        )
        assertFalse(CertTrust.isTrustFailure(e))
    }

    @Test
    fun `普通 IO 与超时不是证书问题`() {
        assertFalse(CertTrust.isTrustFailure(IOException("unexpected end of stream")))
        assertFalse(CertTrust.isTrustFailure(SocketTimeoutException("timeout")))
        assertFalse(CertTrust.isTrustFailure(null))
    }

    @Test
    fun `reset 文案优先于 cause 链里的证书异常`() {
        val inner = CertPathValidatorException("Trust anchor for certification path not found.")
        val outer = handshake("SSL handshake aborted: Connection reset by peer", inner)

        assertFalse(CertTrust.isTrustFailure(outer))
    }

    @Test
    fun `自引用的 cause 环不死循环`() {
        val a = IOException("a")
        val b = IOException("b")
        a.initCause(b)
        b.initCause(a)

        assertFalse(CertTrust.isTrustFailure(a))
    }
}
