package com.redtv.tv.feature.settings

/**
 * 进设置页后往左列当前分组抢焦点的重试策略（需求#6，2026-11-01）。
 *
 * 单独抽出来是因为焦点最终落在哪一格只有雷电设备轮量得到（uiautomator 读 focused），
 * 而"抢几次、每次隔多久、什么时候必须收手"这三条是能在 JVM 里判对错的策略。
 * 写在 composable 里的话，改坏了要等装机才发现。
 *
 * 为什么必须重试：左列那要等读库结束才进组合，组合前 requestFocus 会抛；冷启动时首页的
 * 抢焦协程还会再抢几次。所以拿到焦点之前要继续争取，拿到（或预算用尽）就永久收手。
 */
internal object SettingsRailFocus {

    /** 预算封顶：宁可首帧偶尔没抢到（用户按一次方向键就能落回左列），也不能无限期跟用户抢焦点 */
    const val MAX_ATTEMPTS = 12

    /** 越往后隔得越久：前几次追组合挂载，后几次追首页那几轮抢焦 */
    fun backoffMs(attempt: Int): Long = 80L * (attempt + 1)

    /** 焦点已经在左列 = 目的达成；预算用尽 = 认输。两种都别再抢 */
    fun shouldStop(hasFocus: Boolean, attempt: Int): Boolean =
        hasFocus || attempt >= MAX_ATTEMPTS
}
