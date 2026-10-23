package com.redtv.tv.feature.player

/** 起播前对「这条地址该怎么喂」的判定结果。 */
internal enum class StreamKind { HLS, PROGRESSIVE, UNKNOWN }

/**
 * 一条线路从「决定试它」到判死的总预算，纯决策、零 Android 依赖。
 *
 * 改前的缺陷：探测（最坏 24.4s）和 READY 看门狗（15s）各花各的，相加 39.4s 才换线；
 * 老人对着"加载中"看到第三十秒，往往已经按返回走了。
 * 摸底（2026-10-23，预置库 54,960 条活线路）里 86.15% 的地址以 .m3u8 结尾、0 条以 .mp4 结尾、
 * 13.85% 没有后缀——后缀能把绝大多数线路一次定死，探测只对剩下那一小撮。
 */
internal object PlayStartBudget {

    /** 单线总预算：探测 + 看门狗加起来的封顶 */
    const val ROUTE_START_BUDGET_MS = 19_000L

    /** 探测的独立预算，只有后缀定不了类型时才花 */
    const val PROBE_BUDGET_MS = 4_000L

    /** 单次探测封顶：整个调用超时就是这个值，预算内最多两次 */
    const val PROBE_ATTEMPT_MS = 2_000L

    /** 看门狗单独上限，沿用改前口径（判死前还会复核 READY，见 shouldAbandonLine） */
    const val START_TIMEOUT_MS = 15_000L

    /** 轮询粒度，也是看门狗的下限：预算花穿也要真看过一次播放器再判死 */
    const val START_POLL_MS = 500L

    private val PROGRESSIVE_SUFFIXES = listOf(".mp4", ".mkv", ".flv", ".avi", ".ts", ".mov")

    /**
     * 后缀定型。查询串与片段先剥掉——今天 0 条地址带 ?/#，但回采来的签名地址会带。
     * 只认结尾，路径中间出现 .m3u8 不算（.../index.m3u8/seg.ts 是真分片地址）。
     */
    fun kindFromUrl(url: String): StreamKind {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".m3u8") -> StreamKind.HLS
            PROGRESSIVE_SUFFIXES.any { path.endsWith(it) } -> StreamKind.PROGRESSIVE
            else -> StreamKind.UNKNOWN
        }
    }

    /** 响应头判 HLS：application/x-mpegURL 与 application/vnd.apple.mpegurl 都要命中 */
    fun hlsFromContentType(contentType: String?): Boolean =
        (contentType ?: "").contains("mpegurl", ignoreCase = true)

    /**
     * 还能发几次探测。瞬时失败重试一次是改前就有的守卫——一次超时就把健康的直连线猜成 HLS，
     * 会白花一条好线；这里把它收进预算：不够一次 2s 封顶的探测就不再重试，直接保守按 HLS。
     */
    fun probeAttemptsLeft(spentMs: Long, attemptsUsed: Int): Int {
        val byTime = ((PROBE_BUDGET_MS - spentMs) / PROBE_ATTEMPT_MS).toInt()
        val byCount = 2 - attemptsUsed
        return if (byTime < byCount) byTime.coerceAtLeast(0) else byCount
    }

    /** 看门狗 = 总预算减去这条线已经花掉的，上限沿用 15s、下限留一次轮询 */
    fun startTimeoutMs(routeSpentMs: Long): Long =
        (ROUTE_START_BUDGET_MS - routeSpentMs).coerceIn(START_POLL_MS, START_TIMEOUT_MS)
}
