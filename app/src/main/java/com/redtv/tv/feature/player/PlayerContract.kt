package com.redtv.tv.feature.player

import com.redtv.tv.core.data.EpisodeDto
import com.redtv.tv.core.data.LineDto
import com.redtv.tv.core.player.coverage
import com.redtv.tv.core.player.coveredCount
import com.redtv.tv.core.player.playableEpisodes

/**
 * 播放失败状态机（远端 20 提交引入的统一失败状态，与 [errorMessage] 并行维护：
 * errorMessage 是终态页面文案，这里给 UI 一条结构化通道按状态展示，而不是在 UI 里猜问题类型）。
 */
enum class PlayerFailureState {
    OFFLINE,
    LINE_FAILED,
    STALLED,
    ALL_LINES_FAILED,
    VIDEO_GONE,
    UNKNOWN
}

data class PlayerUiState(
    val videoId: Long,
    val episodeIndex: Int,
    val resumeSec: Int = 0,
    val lineKey: String? = null,
    val title: String = "",
    val streamUrl: String? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val episodes: List<EpisodeDto> = emptyList(),
    val lines: List<LineDto> = emptyList(),
    /** 自动换线提示，UI 展示后由 clearNotice 消费 */
    val notice: String? = null,
    val episodeIssue: String? = null,
    /** 条目在播放前已被清退：线路列表注定为空，逐条重试是死路，UI 据此退回首页 */
    val videoGone: Boolean = false,
    val goneTitle: String? = null,
    /** 统一失败状态：UI 按它展示结构化提示，不自己在 UI 里猜问题类型 */
    val failureState: PlayerFailureState? = null,
    val failureReason: String? = null,
    val retryHint: String? = null,
    val canRetry: Boolean = false,
    /** 同 URL 的不同起播请求也要重建监听和计时。 */
    val requestId: Long = 0L,
    /**
     * 「决定试这条线」的时刻（elapsedRealtime）。起播总预算从这里起算——
     * 放在状态里而不是播放页里取，是因为地址到手之前还有一段读库/取地址的时间，
     * 那段也是这条线路花的。
     */
    val routeStartAtMs: Long = 0L
)

internal enum class EpisodeMove { MOVED, EDGE, CHOOSE }

/** 按选集区相同的可播条目计数，互补线路也能显示完整目录。 */
fun episodeLabel(state: PlayerUiState): String {
    val selected = state.lines.indexOfFirst { it.lineKey == state.lineKey }
    val all = if (state.lines.isEmpty()) state.episodes else state.lines.playableEpisodes(selected)
    val total = all.coveredCount()
    val current = state.episodes.coveredCount()
    val range = state.episodes.firstOrNull { it.episodeIndex == state.episodeIndex }?.coverage()
    val head = if (range != null && range.first < range.last) "第${range.first}–${range.last}集"
        else "第${state.episodeIndex}集"
    val count = if (all.any { it.episodeIndex > total }) "可播${total}集" else "共${total}集"
    return if (total > current) "$head · $count · 本线${current}集" else "$head · $count"
}

/**
 * 左右键连按合并：按键只累加、不立刻喂给播放器，静默够久才一次性跳到位。
 * 连按是想跳到几分钟外，一段一段 15 秒地 seek 会让 HLS 反复重建缓冲，看着就像卡死。
 * 落点记在首拍的起点上，所以累计期间播放器自己往前走的那几秒不会被算丢。
 */
internal class SkipAccumulator {
    private var anchorMs = 0L
    private var totalSec = 0

    /** 按一次方向键，dir＝带符号步长（秒）；返回气泡要显示的累计秒数 */
    fun press(fromMs: Long, dir: Int): Int {
        if (totalSec == 0) anchorMs = fromMs.coerceAtLeast(0L)
        totalSec += dir
        return totalSec
    }

    /** 静默到期算出一次性落点；没有待落地的按键（含快进快退正好抵消）返回 null */
    fun commitAt(durationMs: Long): Long? {
        val target = peekAt(durationMs)
        totalSec = 0
        return target
    }

    /** 只看不落地：连按期间进度条要跟着指向同一个落点，但 seek 仍要等静默到期 */
    fun peekAt(durationMs: Long): Long? {
        if (totalSec == 0) return null
        // 时长未知时给不出片尾上限，任何落点都可能越过片尾被当成"已播完"；宁可这次不跳
        if (durationMs <= 0) return null
        return (anchorMs + totalSec * 1000L).coerceIn(0L, durationMs)
    }

    /** 换集/换线后累计作废：落点是按上一集的进度算的，再落地会跳到不相干的位置 */
    fun cancel() {
        totalSec = 0
    }
}

/**
 * 续播/换线后的 seek 落点：只有新线路时长已知、且续播点还在片长内才落地。
 * 时长未知时跳过去可能越过片尾，播放器会当成已播完直接进下一集；续播点已到/过了片尾同理，宁可从头播。
 */
internal fun resumeSeekTargetMs(resumeSec: Int, durationMs: Long): Long? {
    if (resumeSec <= 0 || durationMs <= 0) return null
    val target = resumeSec * 1000L
    return if (target < durationMs) target else null
}

/** 气泡跨度用"分+秒"报：连按攒到几分钟外时，"快进 300 秒"要心算，老人算不过来 */
internal fun skipFlashText(totalSec: Int): String {
    if (totalSec == 0) return "已回到原位"
    val abs = if (totalSec < 0) -totalSec else totalSec
    val m = abs / 60
    val s = abs % 60
    val span = when {
        m == 0 -> "$s 秒"
        s == 0 -> "$m 分"
        else -> "$m 分 $s 秒"
    }
    return (if (totalSec > 0) "快进 " else "快退 ") + span
}

/**
 * 判死前复核：这一瞬间播放器其实已经播上了，就不算这条线死了。
 * 弱 CDN 上 15 秒才出首帧、缓冲 10 秒又自己续上是常态，误判会把能看的片源换掉；
 * 全部线路被这样烧完，就会在正常画面上盖一层"所有线路都无法播放"。
 */
internal fun shouldAbandonLine(isReady: Boolean, isPlaying: Boolean): Boolean = !isReady && !isPlaying
