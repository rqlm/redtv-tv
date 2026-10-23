package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 起播预算的纯决策。摸底（2026-10-23，预置库 54,960 条活线路）：86.15% 以 .m3u8 结尾、
 * 0 条以 .mp4 结尾、13.85% 无后缀。这些用例就是把那张表钉成代码。
 */
class PlayStartBudgetTest {

    @Test
    fun `m3u8 后缀直接定 HLS 不花探测`() {
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://play.hhuus.com/play/qaQx4lMe/index.m3u8"))
    }

    @Test
    fun `后缀判定要看剥掉查询串之后的结尾`() {
        // 今天 0 条带 ?/#，但回采的签名地址会带——不剥就把 .m3u8?sign=x 读成定不了类型
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://a.com/x/index.m3u8?token=abc"))
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://a.com/x/index.m3u8#t=10"))
    }

    @Test
    fun `后缀大小写混写也要认`() {
        assertEquals(StreamKind.HLS, PlayStartBudget.kindFromUrl("https://a.com/x/INDEX.M3U8"))
        assertEquals(StreamKind.PROGRESSIVE, PlayStartBudget.kindFromUrl("https://a.com/x/Y.MP4"))
    }

    @Test
    fun `直连视频文件后缀定 progressive`() {
        for (u in listOf("https://a.com/1.mp4", "https://a.com/2.mkv", "https://a.com/3.flv",
                         "https://a.com/4.avi", "https://a.com/5.ts", "https://a.com/6.mov")) {
            assertEquals(StreamKind.PROGRESSIVE, PlayStartBudget.kindFromUrl(u))
        }
    }

    @Test
    fun `没有后缀的线路定不了类型`() {
        // 摸底里的 13.85%：/share/<hex> 与 play.hhuus.com 的裸 /play/<token>
        assertEquals(StreamKind.UNKNOWN, PlayStartBudget.kindFromUrl("https://vip.ffzy-play9.com/share/ff5f900bac84c058978c6b16f895131f"))
        assertEquals(StreamKind.UNKNOWN, PlayStartBudget.kindFromUrl("https://play.hhuus.com/play/penlQx5b"))
    }

    @Test
    fun `把 m3u8 只当路径中间一段不算后缀`() {
        // 这条防的是"看到 m3u8 字样就下结论"：真实形状是 .../index.m3u8/seg.ts，喂 HLS 会错
        assertEquals(StreamKind.PROGRESSIVE, PlayStartBudget.kindFromUrl("https://a.com/index.m3u8/seg.ts"))
    }

    @Test
    fun `空地址不猜类型`() {
        assertEquals(StreamKind.UNKNOWN, PlayStartBudget.kindFromUrl(""))
    }

    @Test
    fun `响应头认两种 mpegurl 写法`() {
        // 与改前 sniffHls 同一口径：application/x-mpegURL 与 application/vnd.apple.mpegurl 都算
        assertTrue(PlayStartBudget.hlsFromContentType("application/x-mpegURL"))
        assertTrue(PlayStartBudget.hlsFromContentType("application/vnd.apple.mpegurl; charset=utf-8"))
        assertFalse(PlayStartBudget.hlsFromContentType("video/mp4"))
        assertFalse(PlayStartBudget.hlsFromContentType(null))
    }

    @Test
    fun `探测预算内最多两次`() {
        assertEquals(2, PlayStartBudget.probeAttemptsLeft(spentMs = 0L, attemptsUsed = 0))
        // 一次花满 2s 后，只剩一次
        assertEquals(1, PlayStartBudget.probeAttemptsLeft(spentMs = 2_000L, attemptsUsed = 1))
        // 只剩 1.5s 不够再发一次 2s 封顶的探测：就此收口
        assertEquals(0, PlayStartBudget.probeAttemptsLeft(spentMs = 2_500L, attemptsUsed = 1))
        // 预算花穿
        assertEquals(0, PlayStartBudget.probeAttemptsLeft(spentMs = 4_000L, attemptsUsed = 2))
        // 已经用过两次，一秒都没花也不许第三次
        assertEquals(0, PlayStartBudget.probeAttemptsLeft(spentMs = 0L, attemptsUsed = 2))
    }

    @Test
    fun `看门狗拿总预算减去这条线已经花掉的`() {
        assertEquals(15_000L, PlayStartBudget.startTimeoutMs(routeSpentMs = 0L))
        assertEquals(15_000L, PlayStartBudget.startTimeoutMs(routeSpentMs = 4_000L)) // 19-4=15，封顶仍是 15
        assertEquals(10_000L, PlayStartBudget.startTimeoutMs(routeSpentMs = 9_000L))
        assertEquals(500L, PlayStartBudget.startTimeoutMs(routeSpentMs = 19_000L))
        assertEquals(500L, PlayStartBudget.startTimeoutMs(routeSpentMs = 60_000L)) // 花穿也不低于一次轮询
    }

    @Test
    fun `单线最坏就是总预算`() {
        // 探测花满 + 看门狗拿剩余 == 总预算，不许出现"探测之外再加 15 秒"
        val worst = PlayStartBudget.PROBE_BUDGET_MS + PlayStartBudget.startTimeoutMs(PlayStartBudget.PROBE_BUDGET_MS)
        assertEquals(PlayStartBudget.ROUTE_START_BUDGET_MS, worst)
    }

    @Test
    fun `预算常量钉死口径`() {
        assertEquals(19_000L, PlayStartBudget.ROUTE_START_BUDGET_MS)
        assertEquals(4_000L, PlayStartBudget.PROBE_BUDGET_MS)
        assertEquals(2_000L, PlayStartBudget.PROBE_ATTEMPT_MS)
        assertEquals(15_000L, PlayStartBudget.START_TIMEOUT_MS)
        assertEquals(500L, PlayStartBudget.START_POLL_MS)
    }
}
