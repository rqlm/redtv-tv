package com.redtv.tv.core.util

import kotlin.math.min

object PlayerDiagnostics {
    private val KEYWORDS = listOf(
        "PlayerStall",
        "触发换线",
        "判死复核",
        "起播超时",
        "播放器报错",
        "缓冲结束",
        "跳过中插广告",
        "本集中插广告"
    )

    fun summarizeRecent(limit: Int = 12): String {
        val lines = RedLogger.snapshot(limit * 10)
        val matches = lines
            .asReversed()
            .filter { line -> KEYWORDS.any { keyword -> line.contains(keyword) } }
            .take(limit)
            .map { compact(LogSafe.message(it)) }

        return when {
            matches.isEmpty() -> "最近没有播放稳定性事件。"
            else -> "最近播放事件:\n${matches.joinToString(separator = "\n")}"
        }
    }

    private fun compact(line: String): String {
        val trimmed = line.trim()
        val afterFirst = trimmed.substringAfterLast(']')
        val afterSecond = afterFirst.substringAfterLast(']')
        return (afterSecond.ifBlank { trimmed }).trim()
    }
}
