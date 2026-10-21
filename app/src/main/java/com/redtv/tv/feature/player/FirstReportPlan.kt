package com.redtv.tv.feature.player

/**
 * 首报留痕这一拍该做什么。
 *
 * 起播 5 秒先落一条进度，之后每 15 秒跟一次。弱线首帧实测要 8–24 秒，5 秒到点多半还在缓冲；
 * 原先直接静默跳过，于是第一条留痕要等到 20 秒——翻两分钟就退出的片仍可能一条不剩。
 * 首拍撞上缓冲时当场写一行 warn，既留下"这部片起播慢"的痕迹，又不必让下一条再等满 15 秒。
 */
internal object FirstReportPlan {

    enum class Action { REPORT, WARN_BUFFERING, SKIP }

    fun action(isFirstTick: Boolean, playing: Boolean): Action = when {
        isFirstTick && playing -> Action.REPORT
        isFirstTick -> Action.WARN_BUFFERING
        playing -> Action.REPORT
        else -> Action.SKIP
    }
}
