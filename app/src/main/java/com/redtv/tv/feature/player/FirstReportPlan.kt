package com.redtv.tv.feature.player

/**
 * 首报留痕这一拍该做什么。
 *
 * 起播 5 秒先落一条进度，之后每 15 秒跟一次。弱线首帧可达 8–19 秒（单线起播总预算见 PlayStartBudget.ROUTE_START_BUDGET_MS，
 * 改前探测与看门狗各花各的、最坏相加 39.4s，设备侧未证实），5 秒到点多半还没在播；原先直接静默跳过，于是第一条留痕要等到 20 秒——
 * 翻两分钟就退出的片仍可能一条不剩。
 * 首拍没在播（含仍在缓冲、未起播、已暂停）时当场写一行 warn，既留下这一拍没人接的痕，也省掉静默跳过的那一拍。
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
