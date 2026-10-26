package com.redtv.tv.core.player

import android.util.Log
import com.redtv.tv.core.util.HttpClient
import com.redtv.tv.core.util.LogSafe
import java.io.ByteArrayOutputStream

/**
 * HLS 中插广告探测。
 *
 * 公益红色剧场没有广告位，但源站把博彩广告直接拼进了流里：实测同一段广告 TS 逐字节出现在
 * 毫不相干的剧（长征大会师/亮剑/敌营十八年）第 6 分钟与第 28 分钟，文件名按集重算哈希，
 * 所以按 URL 拉黑无效，只能靠播放表结构识别后跳过。
 */
object HlsAdSkimmer {

    const val TAG = "HlsAdSkimmer"

    /** 广告块时长上下界：实测 ffm3u8 每集 20s + 17s 两段 */
    private const val AD_MIN_MS = 8_000L
    private const val AD_MAX_MS = 60_000L

    /** 与相邻拼接点的最小间隔：量子/天堂部分流每 ~40s 就有一个复用噪声标记，靠这条排除 */
    private const val ISOLATION_MS = 60_000L

    /** 距片头片尾不足总时长 2% 的块不判广告：那往往是正片自己的片头曲，误跳会吞掉内容 */
    private const val EDGE_RATIO = 0.02

    /** 播放表上限：723 段的表约 65KB，超出即视为异常响应 */
    private const val MAX_PLAYLIST_BYTES = 512 * 1024

    /** 先探这一段：不是 #EXTM3U 开头就收手，避免把 mp4 直连地址整段拉下来 */
    private const val PROBE_BYTES = 4096

    /**
     * 取播放表并算出广告时间窗（毫秒，闭区间）。任何异常一律返回空表——宁可不跳，不可乱跳。
     * 由播放页在后台线程调用，不占起播路径。
     */
    fun fetchAdWindowsMs(url: String): List<LongRange> = runCatching {
        val first = readPlaylist(url) ?: return emptyList()
        if (!first.contains("#EXT-X-STREAM-INF")) return@runCatching adWindowsMs(first)
        val child = resolveChild(first, url) ?: return emptyList()
        val second = readPlaylist(child) ?: return emptyList()
        adWindowsMs(second)
    }.getOrElse {
        Log.w(TAG, "播放表探测失败，本轮不跳广告: ${LogSafe.message(it.message)}")
        emptyList()
    }

    /** 多码率主表取第一条子表地址（与 ExoPlayer 的默认选择一致），地址按主表位置解析 */
    internal fun resolveChild(playlist: String, baseUrl: String): String? {
        val child = playlist.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?: return null
        return resolveUrl(baseUrl, child)
    }

    /**
     * 子表地址解析。源站的主表里四类写法都出现过：绝对地址、协议相对（`//cdn/...`）、
     * 根相对（`/root/...`）与普通相对路径；主表本身还可能只有 host、没有路径。
     * 只手拼"最后一段斜杠 + 地址"会把前两类拼成 `https://host/dir//...`，基址无路径时更会拼出 `https:/x`。
     */
    internal fun resolveUrl(baseUrl: String, child: String): String {
        if (child.startsWith("http://") || child.startsWith("https://")) return child
        val schemeEnd = baseUrl.indexOf("://")
        if (schemeEnd <= 0) return child
        val scheme = baseUrl.substring(0, schemeEnd)
        if (child.startsWith("//")) return "$scheme:$child"
        val authorityStart = schemeEnd + 3
        val pathStart = baseUrl.indexOf('/', authorityStart).let { if (it < 0) baseUrl.length else it }
        val authority = baseUrl.substring(authorityStart, pathStart)
        if (child.startsWith("/")) return "$scheme://$authority$child"
        val dirEnd = baseUrl.lastIndexOf('/').coerceAtLeast(pathStart)
        return baseUrl.substring(0, dirEnd) + "/" + child
    }

    /** 播放表正文 → 广告窗：被一对孤立 DISCONTINUITY 夹住、时长 8~60 秒的分段块 */
    internal fun adWindowsMs(playlist: String): List<LongRange> {
        val starts = ArrayList<Long>()
        val disc = ArrayList<Boolean>()
        var t = 0L
        var pendingDurMs = 0L
        var pendingDisc = false

        for (raw in playlist.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") ->
                    pendingDurMs = ((line.substring(8).substringBefore(',').toDoubleOrNull() ?: 0.0) * 1000).toLong()

                line.startsWith("#EXT-X-DISCONTINUITY") -> pendingDisc = true

                line.isEmpty() || line.startsWith("#") -> Unit

                else -> {
                    starts.add(t)
                    disc.add(pendingDisc)
                    t += pendingDurMs
                    pendingDurMs = 0L
                    pendingDisc = false
                }
            }
        }
        if (starts.size < 3) return emptyList()

        val totalMs = t
        // 首段前的拼接点是复用器习惯，不是广告边界
        val marks = ArrayList<Int>(starts.size)
        for (i in 1 until starts.size) if (disc[i]) marks.add(i)

        val windows = ArrayList<LongRange>()
        for (k in 0 until marks.size - 1) {
            val a = starts[marks[k]]
            val b = starts[marks[k + 1]]
            val gap = b - a
            if (gap < AD_MIN_MS || gap > AD_MAX_MS) continue
            if (k > 0 && a - starts[marks[k - 1]] <= ISOLATION_MS) continue
            if (k + 2 < marks.size && starts[marks[k + 2]] - b <= ISOLATION_MS) continue
            if (a < totalMs * EDGE_RATIO || b > totalMs * (1 - EDGE_RATIO)) continue
            windows.add(a..b)
        }
        return windows
    }

    /**
     * 拉取播放表正文；响应不像 m3u8（直连 mp4）时读满首块即收手并返回 null。
     * 失败必须留痕："广告又开始跳了"这类问题只能从这里的日志起查。
     */
    private fun readPlaylist(url: String): String? = runCatching {
        HttpClient.probeGet(url).use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "播放表响应 HTTP ${response.code}，本轮不跳广告: ${LogSafe.url(url)}")
                return@runCatching null
            }
            val body = response.body ?: return@runCatching null
            val out = ByteArrayOutputStream(PROBE_BYTES * 16)
            val buf = ByteArray(PROBE_BYTES)
            var headerChecked = false
            body.byteStream().use { ins ->
                while (out.size() < MAX_PLAYLIST_BYTES) {
                    val read = ins.read(buf)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    if (!headerChecked && out.size() >= PROBE_BYTES) {
                        headerChecked = true
                        if (!out.toString("UTF-8").trimStart().startsWith("#EXTM3U")) break
                    }
                }
            }
            val text = out.toString("UTF-8")
            if (!text.trimStart().startsWith("#EXTM3U")) null else text
        }
    }.onFailure { Log.w(TAG, "播放表读取异常，本轮不跳广告: ${LogSafe.message(it.message)}") }
        .getOrNull()
}
