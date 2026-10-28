package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 入库口的状态判定只剩这一格纯逻辑，所以能钉死四件事：
 * 出厂阈值谁都压不住；命中才压 0；配额满了照收且计数不涨、并打上超配额标记；未命中不涨计数。
 * 第 3 条是防"模型文件坏了 → 一天之内静默把片库长片能力清零"的那道闸，
 * 而超配额标记是这道闸唯一的可观测出口——配额用满后照收的那些条目进了片库也不留痕，
 * 没有这个数就分不清"模型没坏"和"模型坏了但配额刚好兜住"。
 */
class CollectorFilterGateTest {

    private val hitModel = FilterModel(mapOf("t:总裁" to 1.8342), blockThreshold = 0.8)
    private val shipped = FilterModel(mapOf("t:总裁" to 1.8342), FilterModel.DISABLED_THRESHOLD)

    @Test
    fun `出厂阈值下连命中特征的也照收`() {
        assertEquals(
            GateOutcome(status = 1, blockedSoFar = 0, overQuota = false),
            CollectorService.decideStatus(FilterInput("总裁的替身新娘"), shipped, blockedSoFar = 0)
        )
        assertEquals(
            GateOutcome(status = 1, blockedSoFar = 7, overQuota = false),
            CollectorService.decideStatus(FilterInput("总裁的替身新娘"), shipped, blockedSoFar = 7)
        )
    }

    @Test
    fun `开启后命中特征压成拦停态并把计数推进一格`() {
        assertEquals(
            GateOutcome(status = 0, blockedSoFar = 1, overQuota = false),
            CollectorService.decideStatus(FilterInput("总裁的替身新娘"), hitModel, blockedSoFar = 0)
        )
    }

    @Test
    fun `配额用满时拦停改成照收，计数不再推进并打上超配额标记`() {
        val quota = CollectorService.BLOCK_QUOTA_PER_ROUND
        assertEquals(
            GateOutcome(status = 1, blockedSoFar = quota, overQuota = true),
            CollectorService.decideStatus(FilterInput("总裁的替身新娘"), hitModel, blockedSoFar = quota)
        )
    }

    @Test
    fun `没命中特征的既不收进拦停态也不消耗配额`() {
        assertEquals(
            GateOutcome(status = 1, blockedSoFar = 3, overQuota = false),
            CollectorService.decideStatus(FilterInput("亮剑"), hitModel, blockedSoFar = 3)
        )
    }

    /**
     * 三种"照收"里只有配额用满那一种算超配额：
     * 配额已满但题名没命中特征的（第一句）、出厂阈值下命中特征也照收的（第二句）、
     * 配额还差一格才满的（第三句，此时仍是拦停）。把标记错打在它们身上，
     * 完成提示就会天天喊"配额用满"，等于没有这个数。
     */
    @Test
    fun `照收的另外两种形态都不算超配额`() {
        val quota = CollectorService.BLOCK_QUOTA_PER_ROUND
        assertFalse(CollectorService.decideStatus(FilterInput("亮剑"), hitModel, blockedSoFar = quota).overQuota)
        assertFalse(CollectorService.decideStatus(FilterInput("总裁的替身新娘"), shipped, blockedSoFar = quota).overQuota)
        assertFalse(CollectorService.decideStatus(FilterInput("总裁的替身新娘"), hitModel, blockedSoFar = quota - 1).overQuota)
    }

    /**
     * 入库闸门本体是纯函数，上面那些已经把它的三种出口钉死了；剩下**唯一钉不住的**是调用点：
     * `CollectorService` 那一行到底把没把源站简介交给模型。它一旦只喂题名，采集侧就永远产不出
     * `d:` 证据——模型里那两千片简介片段在入库口形同不存在，而这一格没有任何 JVM 可执行的接缝
     * （整段在 Room 事务里，见计划 Global Constraints #8）。所以用源码文本守，手法同
     * `BlockedRowsSqlTest` / `LibraryBackupRowProbeGuardTest`。
     *
     * `CmsItem.desc` 是 `String?`，`FilterInput.synopsis` 是非空 `String`：必须 `.orEmpty()`，
     * 少一次就编译不过；把 desc 整个丢掉（写回 `FilterInput(item.name)`）能编译、但行为退化成
     * 只看题名——那正是这条守卫要拦的那一步。
     */
    @Test
    fun `入库调用点必须把源站简介一起交给模型`() {
        val source = listOf(
            "src/main/java/com/redtv/tv/core/spider/CollectorService.kt",
            "app/src/main/java/com/redtv/tv/core/spider/CollectorService.kt"
        ).map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 CollectorService.kt，守卫失效")
        assertTrue(
            "采集闸门又只看题名了：简介为主的模型在入库口拿不到任何简介证据",
            source.contains("FilterInput(item.name, item.desc.orEmpty())")
        )
        assertFalse(
            "decideStatus 的调用点还留着只喂题名的 FilterInput(item.name)",
            source.contains("FilterInput(item.name)")
        )
    }
}
