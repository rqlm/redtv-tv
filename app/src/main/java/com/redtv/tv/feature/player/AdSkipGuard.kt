package com.redtv.tv.feature.player

/**
 * 广告窗跳过的**决策**：当前位置落在哪个还没跳过的窗里，就跳到那个窗尾 + [LAND_OFFSET_MS]。
 * 这里只回答"该不该跳、跳到哪"；窗本身怎么认（时长上下限、孤立性、贴边比例）全在
 * `core/player/HlsAdSkimmer.kt`，那个文件同时给出 `AD_MIN_MS` / `AD_MAX_MS` / `ISOLATION_MS` / `EDGE_RATIO` 的实测出处。
 */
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
