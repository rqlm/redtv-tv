package com.redtv.tv.core.spider

import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.Mod1Scorer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 入库口的状态判定只剩这一格纯逻辑，所以能钉死三态的每一种落点：
 * 符合照收（可见）、待确认照收但不可见（状态=2）、不符合拦停（status=0，本段计数 +1）、
 * 配额用满后的不符合照收但必须留 overQuota 痕迹；模型没装时旧通道永不拦停。
 * 第 4 条是防"模型文件坏了 → 一天之内静默把片库长片能力清零"的那道闸，
 * 而超配额标记是这道闸唯一的可观测出口——配额用满后照收的那些条目进了片库也不留痕，
 * 没有这个数就分不清"模型没坏"和"模型坏了但配额刚好兜住"。
 */
class CollectorFilterGateTest {

    private val fitAll = Mod1Scorer { 0.99 }
    private val rejectAll = Mod1Scorer { 0.10 }
    private val longSynopsis = "本剧讲述敌后武工队与日军周旋的故事".repeat(3)

    @Test
    fun `符合入库为可见且 mod1_state=1`() {
        val gate = CollectorService.decideStatus("某剧", longSynopsis, fitAll, FilterModel.EMPTY, blockedSoFar = 0)
        assertEquals(1, gate.status)
        assertEquals(FilterRouter.STATE_FIT, gate.mod1State)
        assertEquals(0, gate.blockedSoFar)
    }

    @Test
    fun `不符合拦停为 status=0 且 mod1_state=0`() {
        val gate = CollectorService.decideStatus("某剧", longSynopsis, rejectAll, FilterModel.EMPTY, blockedSoFar = 3)
        assertEquals(0, gate.status)
        assertEquals(FilterRouter.STATE_REJECT, gate.mod1State)
        assertEquals(4, gate.blockedSoFar)
    }

    @Test
    fun `待确认仍然入库可见`() {
        val gate = CollectorService.decideStatus("某剧", longSynopsis, Mod1Scorer { 0.5 }, FilterModel.EMPTY, 0)
        assertEquals(1, gate.status)
        assertEquals(FilterRouter.STATE_DOUBT, gate.mod1State)
    }

    @Test
    fun `配额用满照收且可见为符合态`() {
        val gate = CollectorService.decideStatus(
            "某剧", longSynopsis, rejectAll, FilterModel.EMPTY, blockedSoFar = 200, quota = 200
        )
        assertEquals(1, gate.status)
        assertEquals(FilterRouter.STATE_FIT, gate.mod1State)
        assertTrue(gate.overQuota)
        assertEquals(200, gate.blockedSoFar)
    }

    @Test
    fun `模型没装时旧通道永不拦停`() {
        val legacy = FilterModel(mapOf("t:总裁" to 5.0), 1.01)
        val gate = CollectorService.decideStatus("总裁的替身", "", null, legacy, 0)
        assertEquals(1, gate.status)
        assertEquals(FilterRouter.STATE_FIT, gate.mod1State)
        assertFalse(gate.overQuota)
    }

    /**
     * 差一格仍拦：配额边界是"已满才照收"，不是"超过才照收"。
     * 这一条钉住差一格时的三件事——状态仍是拦停、本段计数推进到配额、且不算超配额。
     * （`>=` 与 `>` 的分叉只发生在"恰好已满"那一格，由上面「配额用满照收」那条覆盖；
     *   这里杀的是把配额线提前一格、或漏掉计数推进这类改动。）
     */
    @Test
    fun `配额边界差一格仍拦停且不超配额`() {
        val quota = CollectorService.BLOCK_QUOTA_PER_ROUND
        val gate = CollectorService.decideStatus(
            "某剧", longSynopsis, rejectAll, FilterModel.EMPTY, blockedSoFar = quota - 1
        )
        assertEquals(0, gate.status)
        assertEquals(FilterRouter.STATE_REJECT, gate.mod1State)
        assertEquals(quota, gate.blockedSoFar)
        assertFalse(gate.overQuota)
    }

    /**
     * 入库闸门本体是纯函数，上面那些已经把三态出口钉死了；剩下**唯一钉不住的**是接线：
     * 第一，调用点到底把没把源站简介交给模型。它一旦只喂题名，采集侧就永远产不出
     * `d:` 证据——模型里那两千片简介片段在入库口形同不存在，而这一格没有任何 JVM 可执行的接缝
     * （整段在 Room 事务里，见计划 Global Constraints #8）。所以用源码文本守，手法同
     * `BlockedRowsSqlTest` / `LibraryBackupRowProbeGuardTest`。
     *
     * 第二，`VideoEntity` 到底有没有把判定出来的三态写进库。这一句同样没有 JVM 可执行接缝，
     * 不钉住就等于"三态写库"这个任务的产出没验——改回常量态必须在这里露头。
     */
    @Test
    fun `入库调用点把简介交给模型并把三态写进库`() {
        val source = listOf(
            "src/main/java/com/redtv/tv/core/spider/CollectorService.kt",
            "core/spider/src/main/java/com/redtv/tv/core/spider/CollectorService.kt",
            "app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt"
        ).map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 CollectorService.kt，守卫失效")

        val callSite = source.substringAfter("val gate = decideStatus(")
            .substringBefore("val status = gate.status")
        assertTrue(
            "采集闸门又只看题名了：简介为主的模型在入库口拿不到任何简介证据",
            callSite.contains("item.name") && callSite.contains("item.desc.orEmpty()")
        )
        assertFalse(
            "decideStatus 的调用点还留着只喂题名的 FilterInput(item.name)",
            source.contains("FilterInput(item.name)")
        )
        assertTrue(
            "VideoEntity 没把三态写进库：mod1_state 又被固定成常量了",
            source.contains("mod1State = gate.mod1State,")
        )
    }
}
