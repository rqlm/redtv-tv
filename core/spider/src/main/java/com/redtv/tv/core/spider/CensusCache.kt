package com.redtv.tv.core.spider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 证书普查缓存的编解码与 TTL。全部是纯函数：普查本体要连网、要写库，只有这一层能在 JVM 里钉死。
 *
 * TTL 只决定「要不要重探」，**过期记录不丢弃**：UNTRUSTED 即使过期也继续按不可信对待，
 * 直到探测把它翻成可信。宁可保守降权，也不因为缓存过期悄悄恢复一条坏线。
 */
internal object CensusCache {

    private const val TRUSTED_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val UNTRUSTED_TTL_MS = 24L * 60 * 60 * 1000
    private const val UNKNOWN_TTL_MS = 60L * 60 * 1000

    fun encode(records: Map<String, CertCensus.Record>): Set<String> =
        records.mapTo(LinkedHashSet()) { (host, record) ->
            "${host.lowercase()}|${record.verdict.name}|${record.atMs}"
        }

    fun decode(raw: Set<String>?): Map<String, CertCensus.Record> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, CertCensus.Record>()
        for (line in raw) {
            val parts = line.split('|')
            if (parts.size != 3) continue
            val host = parts[0].trim().lowercase()
            if (host.isEmpty()) continue
            val verdict = runCatching { CertCensus.Verdict.valueOf(parts[1]) }.getOrNull() ?: continue
            val atMs = parts[2].toLongOrNull() ?: continue
            out[host] = CertCensus.Record(verdict, atMs)
        }
        return out
    }

    fun isFresh(record: CertCensus.Record, nowMs: Long): Boolean {
        val age = nowMs - record.atMs
        return age >= 0 && age < ttlMs(record.verdict)
    }

    private fun ttlMs(verdict: CertCensus.Verdict): Long = when (verdict) {
        CertCensus.Verdict.TRUSTED -> TRUSTED_TTL_MS
        CertCensus.Verdict.UNTRUSTED -> UNTRUSTED_TTL_MS
        CertCensus.Verdict.UNKNOWN -> UNKNOWN_TTL_MS
    }
}

/** URL → 小写主机；非 https 或解析不出一律 null（这些线路按采集基线 weight=0 处理） */
internal fun httpsHost(url: String): String? {
    val parsed = url.trim().toHttpUrlOrNull() ?: return null
    if (!parsed.isHttps) return null
    return parsed.host.lowercase()
}
