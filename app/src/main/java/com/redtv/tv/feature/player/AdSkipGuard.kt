package com.redtv.tv.feature.player

internal object AdSkipGuard {
    const val LAND_OFFSET_MS = 200L

    fun decide(
        posMs: Long,
        isPlaying: Boolean,
        windows: List<LongRange>,
        skipped: Set<LongRange>,
    ): LongRange? {
        if (!isPlaying) return null
        return windows.firstOrNull { posMs >= it.first && posMs <= it.last && it !in skipped }
    }
}
