package com.redtv.tv.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DEF-Q2A「抢焦循环空转到跑满十轮」（≈5.7 秒，logcat 里十行 restore#n 一模一样）。
 *
 * 两条真实触发都钉在这里：r4 的 `target=null req=IllegalStateException key=resume-1565`
 * （卡片已从栏里没了，行号都算不出来）与 r5 的 `key=latest-1692`（那张卡还在，但一直没组合出来）。
 * 旧循环只认「落上/让位/键清空」三个出口，这两种情形一律走满十轮。
 */
class HomeFocusRestoreTest {

    @Test
    fun `r4 目标卡不在页上，第一轮就收手`() {
        assertEquals(
            RestoreOutcome.CardGone,
            HomeFocusRestore.decide(
                evented = false, last = "resume-1565", key = "resume-1565",
                target = null, reqFailed = true, reqFailStreak = 1
            )
        )
    }

    @Test
    fun `r5 滚到了那一行却连续组合不出来，认输`() {
        assertEquals(
            RestoreOutcome.NeverComposed,
            HomeFocusRestore.decide(
                evented = false, last = "latest-1692", key = "latest-1692",
                target = 3, reqFailed = true, reqFailStreak = 2
            )
        )
    }

    @Test
    fun `第一轮抛错不算组合不出来`() {
        // scrollToItem 之后那张卡要下一帧才组合，首轮 requestFocus 抛错是设计内的
        assertEquals(
            RestoreOutcome.Retry,
            HomeFocusRestore.decide(
                evented = false, last = "latest-1692", key = "latest-1692",
                target = 3, reqFailed = true, reqFailStreak = 1
            )
        )
    }

    @Test
    fun `落上仍是唯一成功出口，哪怕算不出行号`() {
        assertEquals(
            RestoreOutcome.Landed,
            HomeFocusRestore.decide(
                evented = true, last = "resume-1565", key = "resume-1565",
                target = null, reqFailed = true, reqFailStreak = 9
            )
        )
    }

    @Test
    fun `用户自己动了焦点时让位优先于新加的逃逸分支`() {
        assertEquals(
            RestoreOutcome.Yielded,
            HomeFocusRestore.decide(
                evented = true, last = "grid-77", key = "resume-1565",
                target = null, reqFailed = true, reqFailStreak = 9
            )
        )
    }

    @Test
    fun `键被清空仍然停止`() {
        assertEquals(
            RestoreOutcome.KeyCleared,
            HomeFocusRestore.decide(
                evented = false, last = null, key = "resume-1565",
                target = 2, reqFailed = false, reqFailStreak = 0
            )
        )
    }

    @Test
    fun `什么都没发生时继续下一轮`() {
        assertEquals(
            RestoreOutcome.Retry,
            HomeFocusRestore.decide(
                evented = false, last = "resume-1565", key = "resume-1565",
                target = 2, reqFailed = false, reqFailStreak = 0
            )
        )
    }

    /**
     * 返回首页要不要恢复焦点：只有"冷启动且那次抢焦还没落地"这一种情形必须拦住。
     * 旧门禁只看 resumeFocusDone，而这枚标记只在冷启动落地时置真——老盒子整场会话都抢不上，
     * 于是从详情/播放页返回首页时恢复路径被永久挡住。
     */
    @Test
    fun `冷启动那次还没抢到焦点时返回首页不恢复`() {
        assertFalse(HomeFocusRestore.shouldRestoreFocus(coldStartCandidate = true, resumeFocusDone = false))
    }

    @Test
    fun `冷启动确认抢焦失败后返回首页仍然恢复`() {
        assertTrue(HomeFocusRestore.shouldRestoreFocus(coldStartCandidate = true, resumeFocusDone = true))
    }

    @Test
    fun `非冷启动会话返回首页一律恢复`() {
        assertTrue(HomeFocusRestore.shouldRestoreFocus(coldStartCandidate = false, resumeFocusDone = false))
        assertTrue(HomeFocusRestore.shouldRestoreFocus(coldStartCandidate = false, resumeFocusDone = true))
    }
}
