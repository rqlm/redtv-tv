package com.redtv.tv.feature.player

import com.redtv.tv.core.data.LineDto

class PlayerLinePolicy(
    private val lineFailBackoffBaseMs: Long = 30_000L,
    private val lineFailBackoffMaxMs: Long = 300_000L,
    private val lineFailReportCooldownMs: Long = 30_000L
) {
    private val failedLines = mutableSetOf<String>()
    private val lineFailCounts = mutableMapOf<String, Int>()
    private val lineFailCooldownUntilMs = mutableMapOf<String, Long>()
    private val lastLineFailAtMs = mutableMapOf<String, Long>()

    fun resetForManualRetry() {
        failedLines.clear()
        lineFailCounts.clear()
        lineFailCooldownUntilMs.clear()
        lastLineFailAtMs.clear()
    }

    fun resetForEpisodeChange() {
        resetForManualRetry()
    }

    fun recordFailure(lineKey: String?, nowMs: Long): Boolean {
        if (lineKey == null) return false

        val failCount = (lineFailCounts[lineKey] ?: 0) + 1
        lineFailCounts[lineKey] = failCount

        val backoffMs = computeLineBackoffMs(failCount)
        lineFailCooldownUntilMs[lineKey] = nowMs + backoffMs
        failedLines += lineKey

        val lastAt = lastLineFailAtMs[lineKey]
        if (lastAt == null || nowMs - lastAt >= lineFailReportCooldownMs) {
            lastLineFailAtMs[lineKey] = nowMs
        }
        return true
    }

    fun currentFailedLines(): Set<String> = failedLines.toSet()

    fun isLineInCooldown(lineKey: String, nowMs: Long): Boolean {
        val until = lineFailCooldownUntilMs[lineKey] ?: return false
        return nowMs < until
    }

    fun getNextAvailableLine(lines: List<LineDto>, episodeIndex: Int, nowMs: Long): LineDto? {
        pruneExpiredLineCooldown(nowMs)
        return lines.firstOrNull { line ->
            !isLineInCooldown(line.lineKey, nowMs) &&
                line.lineKey !in failedLines &&
                line.episodes.any { it.episodeIndex == episodeIndex }
        }
    }

    fun shouldStopAllRetry(totalLineCount: Int): Boolean = failedLines.size >= totalLineCount

    private fun pruneExpiredLineCooldown(nowMs: Long) {
        val expired = lineFailCooldownUntilMs.filterValues { it <= nowMs }.keys
        for (lineKey in expired) {
            lineFailCooldownUntilMs.remove(lineKey)
            failedLines.remove(lineKey)
        }
    }

    private fun computeLineBackoffMs(failCount: Int): Long {
        val exponential = lineFailBackoffBaseMs * (1L shl ((failCount - 1).coerceAtMost(4)))
        return exponential.coerceAtMost(lineFailBackoffMaxMs)
    }
}
