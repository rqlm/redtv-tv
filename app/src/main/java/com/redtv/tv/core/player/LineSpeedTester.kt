package com.redtv.tv.core.player

import android.util.Log
import com.redtv.tv.core.data.LineCandidateDto
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.util.CertTrust
import com.redtv.tv.core.util.HttpClient
import com.redtv.tv.core.util.LogSafe
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext

/**
 * 详情页线路测速（SPEED-1）。
 *
 * 用户口径：**进详情页时测这部剧的候选线路**，最快的一条写高 weight 并默认选中；
 * **同一部 12 小时内不重测**；测速赢家覆盖「记忆线路」的默认选中（用户 2026-11-01 裁定、提交 7cf3001：
 * 最流畅的那条压过上次真播过的那条——原「用户手选过的那条永久优先」已撤销，记忆线路只决定测速完成前
 * 那一瞬的起点。那条判断在 DetailViewModel，
 * 这里只管"谁最快"）。详情页那排线路的标题本来就写着"自动选择最流畅的"，而此前它只是
 * 高亮列表第一条——hhyun/feifan 这类历史上 100% 死线恰恰常排第一，所以这是把一句空头承诺补成真的。
 */
object LineSpeed {

    const val TAG = "LineSpeed"

    /** 每条线路最多拉这么多字节 */
    const val MAX_BYTES = 256L * 1024

    /** 每条线路的测速预算：先到为止。慢本身就是这里要测的量，所以超时不重试、不判死 */
    const val BUDGET_MS = 3_000L

    /** 最快那条的权重；其余按名次递减。只给绝对值不累加，否则每 12 小时重测会把 weight 越推越高 */
    private const val WIN_WEIGHT = 100
    private const val RANK_STEP = 10
    private const val MIN_ALIVE_WEIGHT = 10

    /** 一个字节都没拉到：压到所有活线路之下，但不删线——瞬时抖动不该判死一条线路 */
    internal const val DEAD_WEIGHT = -50

    /** 由快到慢：证书不可信的排最后（哪怕字节更多），其次 0 字节，再按速率 */
    fun rank(samples: List<SpeedSample>): List<SpeedSample> =
        samples.sortedWith(
            compareByDescending<SpeedSample> { !it.certRejected }
                .thenByDescending { it.bytes > 0 }
                .thenByDescending { it.bytesPerSec }
                .thenByDescending { it.bytes }
        )

    fun weights(ranked: List<SpeedSample>): Map<String, Int> = ranked.mapIndexed { index, sample ->
        sample.lineKey to when {
            sample.certRejected -> PlayLineEntity.CERT_WEIGHT
            sample.bytes <= 0L -> DEAD_WEIGHT
            else -> maxOf(MIN_ALIVE_WEIGHT, WIN_WEIGHT - index * RANK_STEP)
        }
    }.toMap()
}

/** 一条线路的一次测速样本：[bytes] 是在 [elapsedMs] 内实际收到的字节数；[certRejected] 表示证书链不可信 */
data class SpeedSample(
    val lineKey: String,
    val bytes: Long,
    val elapsedMs: Long,
    val certRejected: Boolean = false,
) {

    /** 整型够用（最快也就几 MB/s），比较时也不受浮点误差影响 */
    val bytesPerSec: Long get() = if (elapsedMs <= 0L) 0L else bytes * 1000 / elapsedMs
}

/** 取字节的部分。判据留在 [LineSpeed] 里可单测，这里靠真机取证。 */
class LineSpeedTester {

    /** 并行测：候选线路分属不同 CDN，串行会让总耗时线性叠加到十几秒 */
    suspend fun measure(candidates: List<LineCandidateDto>): List<SpeedSample> = coroutineScope {
        candidates.map { candidate -> async(Dispatchers.IO) { measureOne(candidate) } }
            .map { it.await() }
    }

    internal suspend fun measureOne(
        candidate: LineCandidateDto,
        clock: () -> Long = System::nanoTime,
        resolveSource: suspend (String) -> String = { byteSource(it) }
    ): SpeedSample {
        // 先解析再起表：多码率线路要读主表和子表才拿得到分片地址，那两次连接的耗时不是"下载用时"，
        // 算进来会让需要多解析一层的线路被系统性压低。解析失败就是没测成，0 字节 / 0ms。
        val url = try {
            resolveSource(candidate.playUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LineSpeed.TAG, "测速解析地址失败，按 0 字节计: ${candidate.lineKey} ${LogSafe.message(e.message)}")
            return SpeedSample(candidate.lineKey, 0L, 0L, CertTrust.isTrustFailure(e))
        }
        val startNs = clock()
        var certRejected = false
        val bytes = try {
            download(url, clock)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            certRejected = CertTrust.isTrustFailure(e)
            Log.w(LineSpeed.TAG, "测速异常，按 0 字节计: ${candidate.lineKey} ${LogSafe.message(e.message)}")
            0L
        }
        return SpeedSample(candidate.lineKey, bytes, (clock() - startNs) / 1_000_000L, certRejected)
    }

    /**
     * 播放地址 → 真正要拉字节的地址。m3u8 只有一两 KB，测它等于测 DNS，所以先读头部判类型：
     * 主播放表下钻一层取媒体表的第一个分片，直连文件（mp4）原样返回。
     * 分片挑选口径与 [HlsAdSkimmer.resolveChild] 一致（首个非 `#` 行）。
     */
    internal suspend fun byteSource(playUrl: String): String {
        val head = readHead(playUrl) ?: return playUrl
        if (!head.trimStart().startsWith("#EXTM3U")) return playUrl
        if (!head.contains("#EXT-X-STREAM-INF")) return HlsAdSkimmer.resolveChild(head, playUrl) ?: playUrl
        val variant = HlsAdSkimmer.resolveChild(head, playUrl) ?: return playUrl
        val media = readHead(variant) ?: return variant
        return HlsAdSkimmer.resolveChild(media, variant) ?: variant
    }

    /** 拉满 [LineSpeed.MAX_BYTES] 或花完 [LineSpeed.BUDGET_MS] 就收手，返回实际字节数 */
    private suspend fun download(url: String, clock: () -> Long = System::nanoTime): Long {
        val deadlineNs = clock() + LineSpeed.BUDGET_MS * 1_000_000L
        val job = currentCoroutineContext()[Job]
        // 提前攥着 Call 发请求：本版 okhttp3.Response 拿不回 call，读体阶段的取消只能靠这里留的引用
        val call = HttpClient.speedCall(url)
        HttpClient.awaitCall(call).use { response ->
            if (!response.isSuccessful) {
                Log.w(LineSpeed.TAG, "测速响应 HTTP ${response.code}: ${LogSafe.url(url)}")
                return 0L
            }
            val body = response.body ?: return 0L
            // WAF/错误页常是 200 + text/html：字节再多也不是流
            val contentType = body.contentType()
            if (contentType?.type == "text" && contentType.subtype == "html") {
                Log.w(LineSpeed.TAG, "测速响应是 HTML 页面，按 0 字节计: ${LogSafe.url(url)}")
                return 0L
            }
            val buf = ByteArray(8 * 1024)
            var total = 0L
            body.byteStream().use { ins ->
                while (total < LineSpeed.MAX_BYTES && clock() < deadlineNs) {
                    // 协程取消（用户离页）：断 socket 提前终止，不再赖满预算；
                    // 正在阻塞的一次 read 由 call.cancel() 立刻打断，取消尾延只剩抛点回到调用方的那几行
                    if (job != null && !job.isActive) {
                        runCatching { call.cancel() }
                        throw CancellationException("离开详情页，测速提前终止")
                    }
                    val read = ins.read(buf)
                    if (read <= 0) break
                    total += read
                }
            }
            return total
        }
    }

    /** 只读头部：够判断类型并拿到第一个分片地址即可。取消必须原样上抛，不能被降级成「没读到」 */
    private suspend fun readHead(url: String): String? = try {
        HttpClient.speedGet(url).use { response ->
            if (!response.isSuccessful) {
                Log.w(LineSpeed.TAG, "测速读播放表 HTTP ${response.code}: ${LogSafe.url(url)}")
                null
            } else {
                val body = response.body ?: return null
                val out = ByteArrayOutputStream(HEAD_BYTES)
                val buf = ByteArray(HEAD_BYTES)
                body.byteStream().use { ins ->
                    val read = ins.read(buf)
                    if (read > 0) out.write(buf, 0, read)
                }
                out.toString("UTF-8")
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(LineSpeed.TAG, "测速读播放表异常: ${LogSafe.message(e.message)}")
        null
    }

    private companion object {
        const val HEAD_BYTES = 4096
    }
}
