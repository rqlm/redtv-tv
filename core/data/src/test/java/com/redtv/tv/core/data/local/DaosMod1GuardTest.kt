package com.redtv.tv.core.data.local

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 目录查询守卫（spec §6.2）：`tb_video` 里带 `status = 1` 的查询必须被**分类**，
 * 目录读路径必须带 `mod1_state = 1`，判重/普查/复查路径必须不带。
 *
 * 判据是"每个查询都被分过类"，不是写死条数：以后新增一条 `status = 1` 查询，忘了归类的测试会红。
 */
class DaosMod1GuardTest {

    private val src = File("src/main/java/com/redtv/tv/core/data/local/VideoDao.kt").readText()

    private val catalog = setOf("getLatestBrief", "getCatalogKeys", "getBriefByIds", "getById")

    /**
     * 判重/普查路径：刻意**不**过滤 mod1_state——待确认行仍是已入库条目，
     * 拦在判重之外就会被重复采集。`getMod1BackfillRows` 要读的正是还没判的那批，更不能过滤。
     * 复查路径（`getReviewRows` / `countReviewDoubtRows`）反过来**只认** `mod1_state = 2`：
     * 这一页已经从「全部新增」收窄成「只查模型待确认的」，判符合的活条目不该出现。
     *
     * 名单必须与 `Daos.kt` 里真实的 `tb_video` + `status = 1` 查询一一对应：
     * 多一个，第二条测试会 `getValue` 抛异常；少一个，第一条测试立刻报"未被归类"。
     */
    private val exempt = setOf(
        "countActive",
        "getActiveForDedup",
        "getActiveIdsByTitleYear",
        "getActiveTitleRows",
        "getActiveSingleEpisodeIds",
        "normalizeTombstoneStatus",
        "getReviewRows",
        "countReviewDoubtRows",
        "markReviewedTombstone",
        "getMod1BackfillRows",
        "restoreFromTombstone",
        "releaseBlocked"
    )

    /** 把 Daos.kt 按 @Query 切开，取紧随其后的 fun 名与那一段 SQL */
    private fun queries(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (chunk in src.split("@Query(").drop(1)) {
            val name = Regex("""fun\s+(\w+)\s*\(""").find(chunk)?.groupValues?.get(1) ?: continue
            val sql = chunk.substringBefore("fun ")
            if ("tb_video" in sql && "status = 1" in sql) out[name] = sql
        }
        return out
    }

    @Test fun `目录查询必须过滤 mod1_state 且清单覆盖全部 status=1 查询`() {
        val q = queries()
        assertEquals("未被归类的 status=1 查询", emptySet<String>(), q.keys - catalog - exempt)
        catalog.forEach { name ->
            assertTrue("$name 不在 status=1 查询里（改名了？）", name in q)
            assertTrue("$name 缺 mod1_state = 1", "mod1_state = 1" in q.getValue(name))
        }
    }

    @Test fun `非目录查询不许混进 mod1_state 过滤`() {
        val q = queries()
        // 这两条 UPDATE 的任务就是把状态写回 1，天然带 `mod1_state = 1` 这五个字符，不参与这条判据
        (exempt - setOf("releaseBlocked", "restoreFromTombstone")).forEach { name ->
            assertTrue("$name 不在 status=1 查询里（改名了？）", name in q)
            assertTrue("$name 不该过滤 mod1_state", "mod1_state = 1" !in q.getValue(name))
        }
    }
}
