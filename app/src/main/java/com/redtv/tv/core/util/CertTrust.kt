package com.redtv.tv.core.util

import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * 证书不可信判据（CERT-PROBE）。
 *
 * 只认「证书链在本机系统信任库里找不到锚点」这一类失败；TLS 被重置/中断属于网络问题，
 * 绝不能降权——设备实测这两类长相接近（都是 SSLHandshakeException），差别只在 cause 链与文案。
 *
 * 排除规则**整链优先**：只要链上任何一环带 reset 文案，整条链都按非证书问题处理，
 * 免得「握手被掐断」的现场因为夹带一个 cert cause 而被误判成证书死线。
 */
object CertTrust {

    /** 防止被构造出来的异常环把递归拖死；真实链远短于此 */
    private const val MAX_NODES = 16

    private val RESET_MARKERS = listOf("connection reset by peer", "handshake aborted")

    private val TRUST_MARKERS = listOf(
        "trust anchor for certification path not found",
        "pkix path building failed",
        "unable to find valid certification path",
    )

    fun isTrustFailure(error: Throwable?): Boolean {
        val chain = chainOf(error)
        if (chain.any { e -> RESET_MARKERS.any { it in e.message.orEmpty().lowercase() } }) return false
        return chain.any(::matchesTrust)
    }

    /** cause + suppressed 都走一遍，用 seen 集合断环；节点数封顶 */
    private fun chainOf(error: Throwable?): List<Throwable> {
        if (error == null) return emptyList()
        val out = ArrayList<Throwable>(MAX_NODES)
        val seen = HashSet<Throwable>()
        val stack = ArrayDeque<Throwable>()
        stack.add(error)
        while (stack.isNotEmpty() && out.size < MAX_NODES) {
            val current = stack.removeLast()
            if (!seen.add(current)) continue
            out += current
            current.cause?.let { stack.add(it) }
            current.suppressed.forEach { stack.add(it) }
        }
        return out
    }

    private fun matchesTrust(error: Throwable): Boolean =
        error is CertPathValidatorException ||
            error is CertificateException ||
            error is SSLPeerUnverifiedException ||
            TRUST_MARKERS.any { it in error.message.orEmpty().lowercase() }
}
