package com.redtv.tv.feature.home

/**
 * 返回首页时那圈抢焦循环，每一轮该继续还是该收手。
 *
 * 判据全在这里而不在 composable 里，是因为 DEF-Q2A 是「空转到跑满十轮」这类缺陷：
 * 只有把每轮的观测摆成一张表，才测得出逃逸分支到底有没有生效。
 */
internal sealed class RestoreOutcome {
    /** 那张卡真的报了 hasFocus：唯一算成功的出口 */
    object Landed : RestoreOutcome()

    /** 焦点落到了别的卡＝用户自己动了遥控器，再抢就把他的焦点顶掉了 */
    object Yielded : RestoreOutcome()

    /** 回顶按钮把键清了：已经没有要恢复的目标 */
    object KeyCleared : RestoreOutcome()

    /** 目标卡不在页上（行号都算不出来）：再怎么滚也不会出现那张卡 */
    object CardGone : RestoreOutcome()

    /** 行号算得出、滚也滚了，但连续若干轮 requestFocus 都抛错＝那张卡组合不出来 */
    object NeverComposed : RestoreOutcome()

    /** 本轮没收成，下一轮再来 */
    object Retry : RestoreOutcome()
}

internal object HomeFocusRestore {

    /** 抛错要连着两轮才认输：第一轮抛是设计内的——刚 scrollToItem，那张卡要下一帧才组合出来 */
    private const val NEVER_COMPOSED_STREAK = 2

    fun decide(
        evented: Boolean,
        last: String?,
        key: String?,
        target: Int?,
        reqFailed: Boolean,
        reqFailStreak: Int
    ): RestoreOutcome = when {
        evented && last == key -> RestoreOutcome.Landed
        evented && last != null && last != key -> RestoreOutcome.Yielded
        last == null -> RestoreOutcome.KeyCleared
        target == null -> RestoreOutcome.CardGone
        reqFailed && reqFailStreak >= NEVER_COMPOSED_STREAK -> RestoreOutcome.NeverComposed
        else -> RestoreOutcome.Retry
    }

    /**
     * 返回首页要不要恢复离开前那张卡。
     *
     * `resumeFocusDone` 只在冷启动抢焦真落地时置真，抢不上焦点的老盒子整场会话都是 false；
     * 旧门禁只看它，于是那些机器从详情/播放页返回首页时恢复路径被永久挡住。真正的拦阻条件
     * 只有一条：冷启动且那一次抢焦还没落地——此时续播卡上的假框与【确定】兜底正占着这一屏。
     */
    fun shouldRestoreFocus(coldStartCandidate: Boolean, resumeFocusDone: Boolean): Boolean =
        !coldStartCandidate || resumeFocusDone
}
