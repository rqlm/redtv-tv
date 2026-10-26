package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.util.CertTrust
import com.redtv.tv.core.util.HttpClient
import com.redtv.tv.core.util.LogSafe
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 证书普查（CERT-PROBE）。
 *
 * 5.4 万条线路只分布在 53 台 HTTPS 主机上，所以单位是主机而不是线路：每段最多探 12 台、
 * 最多花 30 秒，约 5 段铺完。判坏的主机压到 [PlayLineEntity.CERT_WEIGHT]，
 * **不删行、不判死**；主机恢复可信时只回滚哨兵，不碰测速正权重。
 *
 * 任何非取消异常都在本类内部收口——普查只是给采集加一道旁路，不许把整轮采集带崩。
 */
class CertCensus(
    private val context: Context,
    private val database: () -> AppDatabase,
    private val probe: (String) -> Unit = { HttpClient.certProbe(it) },
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** 单测注入口：NetworkMonitor 在 JVM 未初始化时恒 true，离线分支只能靠注入验证 */
    private val online: () -> Boolean = { NetworkMonitor.currentOnline() },
) {

    enum class Verdict { TRUSTED, UNTRUSTED, UNKNOWN }

    data class Record(val verdict: Verdict, val atMs: Long)

    private val db by lazy { database() }

    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** 段内内存快照：同一段的采集按它给新线路定权，不必每条线路都读 prefs */
    @Volatile
    private var snapshot: Map<String, Record> = emptyMap()

    @Volatile
    private var loaded = false

    /**
     * 每段开跑时调一次（段预算建立之后、源循环之前）。
     * [outOfSegmentBudget] 与内部 30 秒预算任一触顶就收手，刷新点之间不会越过段边界。
     */
    suspend fun runInSegment(outOfSegmentBudget: () -> Boolean) {
        if (!online()) {
            Log.i(TAG, "离线，跳过证书普查")
            return
        }
        val startedAt = clock()
        val outOfBudget = { outOfSegmentBudget() || clock() - startedAt >= BUDGET_MS }

        var records = loadRecords()
        snapshot = records
        loaded = true

        // 先应用缓存：上一段新采进来的是 weight=0，这里按已判坏的主机补成哨兵（幂等）
        records.filterValues { it.verdict == Verdict.UNTRUSTED }.keys.forEach { host ->
            applyUntrusted(host)
        }

        val hosts = try {
            db.playLineDao().getHttpsHosts()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "读 HTTPS 主机列表失败: ${LogSafe.message(e.message)}")
            return
        }

        var probed = 0
        var trusted = 0
        var untrusted = 0
        var unknown = 0
        for (row in hosts) {
            if (probed >= MAX_HOSTS_PER_SEGMENT || outOfBudget()) break
            val host = row.host.lowercase()
            val cached = records[host]
            if (cached != null && CensusCache.isFresh(cached, clock())) continue

            PlaybackGate.awaitQuiet()
            if (outOfBudget()) break

            val verdict = try {
                probe(row.sampleUrl)
                Verdict.TRUSTED
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (CertTrust.isTrustFailure(e)) Verdict.UNTRUSTED else Verdict.UNKNOWN
            }
            records = records + (host to Record(verdict, clock()))
            snapshot = records
            saveRecords(records)
            when (verdict) {
                Verdict.TRUSTED -> { applyTrusted(host); trusted++ }
                Verdict.UNTRUSTED -> { applyUntrusted(host); untrusted++ }
                Verdict.UNKNOWN -> unknown++
            }
            probed++
            pause(PROBE_GAP_MS)
        }
        Log.i(
            TAG,
            "证书普查：探测 $probed 台（可信 $trusted / 不可信 $untrusted / 未知 $unknown），" +
                "用时 ${clock() - startedAt}ms，缓存 ${records.size} 台"
        )
    }

    /** 新采线路的初始权重：缓存里判坏的主机直接写哨兵，其余保持采集基线 0 */
    fun weightFor(url: String): Int {
        val host = httpsHost(url) ?: return 0
        return if (cached()[host]?.verdict == Verdict.UNTRUSTED) PlayLineEntity.CERT_WEIGHT else 0
    }

    private fun cached(): Map<String, Record> {
        if (!loaded) {
            snapshot = loadRecords()
            loaded = true
        }
        return snapshot
    }

    private suspend fun applyUntrusted(host: String) {
        val changed = guard(0, "降权 $host") {
            db.playLineDao().setWeightByUrlPrefix("https://$host", PlayLineEntity.CERT_WEIGHT)
        }
        if (changed > 0) Log.w(TAG, "证书不可信，降权 $changed 条: $host")
    }

    private suspend fun applyTrusted(host: String) {
        val restored = guard(0, "回滚 $host") {
            db.playLineDao().clearCertWeightByUrlPrefix("https://$host", PlayLineEntity.CERT_WEIGHT)
        }
        if (restored > 0) Log.i(TAG, "主机恢复可信，释放 $restored 条: $host")
    }

    private suspend fun <T> guard(fallback: T, what: String, block: suspend () -> T): T =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$what 失败: ${LogSafe.message(e.message)}")
            fallback
        }

    private fun loadRecords(): Map<String, Record> = try {
        CensusCache.decode(prefs.getStringSet(KEY_ENTRIES, null))
    } catch (e: Exception) {
        Log.w(TAG, "证书缓存读取失败: ${LogSafe.message(e.message)}")
        emptyMap()
    }

    private fun saveRecords(records: Map<String, Record>) {
        try {
            prefs.edit().putStringSet(KEY_ENTRIES, CensusCache.encode(records)).apply()
        } catch (e: Exception) {
            Log.w(TAG, "证书缓存写入失败: ${LogSafe.message(e.message)}")
        }
    }

    companion object {
        const val TAG = "CertCensus"
        const val PREFS = "cert_census"
        const val KEY_ENTRIES = "entries"

        /** 每段最多探 12 台：53 台约 5 段铺完 */
        const val MAX_HOSTS_PER_SEGMENT = 12

        /** 每段普查最多花 30 秒，不跟采集正文抢预算 */
        const val BUDGET_MS = 30_000L

        const val PROBE_GAP_MS = 200L
    }
}
