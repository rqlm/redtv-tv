package com.redtv.tv.core.data

import com.redtv.tv.core.data.local.DedupVideoRow
import com.redtv.tv.core.data.local.VideoLineStat
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-10-12 那轮 258 条人工裁决（111 清退 + 147 并入）是对着设备真库逐条裁的，
 * 手抄进代码时抄错一位，开机就会静默删掉或并错一部片。这里把裁决当时快照的
 * 设备真库（1557 条活行 + 线路统计）固化成夹具，逐条回放：
 * ①每条清退的 标题+年份 能唯一认领回它裁决时的那一行；
 * ②把整张点名表喂进真的 resolveAlias，落位结果必须与裁决表逐条相等；
 * ③保留方都是剧集形态（多集），不是电影。
 *
 * 夹具是快照：设备库后来再变化（新采集）不影响它；重生成只换 fixtures 文件，
 * 不改断言——断言钉的是"代码里的表要和裁决时的库对得上"。
 */
class RulingTablesFixtureTest {

    private data class Row(val id: Long, val title: String, val year: String?)

    private class Fixture(
        val rows: List<Row>,
        val stats: Map<Long, VideoLineStat>,
        val merges: Map<Long, Long>,
        val purges: List<Row>
    )

    private fun fixture(): Fixture {
        // L4 阶段 C：测试随数据层搬到 :core:data；夹具仍留在 app（训练器与采集侧守卫共用同一份），
        // 所以按模块根找文件，不再走 classpath（那会要求夹具复制一份进本模块）。
        val lines = listOf(
            // 单测工作目录是模块目录 core/data，故 app 在 ../../app
            File("../../app/src/test/resources/ruling_fixture.tsv"),
            File("app/src/test/resources/ruling_fixture.tsv")
        ).firstOrNull { it.isFile }
            ?.readLines(Charsets.UTF_8)
            ?: error("找不到 ruling_fixture.tsv，测试须从模块根或仓库根跑")
        val rows = mutableListOf<Row>()
        val stats = mutableMapOf<Long, VideoLineStat>()
        val merges = mutableMapOf<Long, Long>()
        val purges = mutableListOf<Row>()
        var section = ""
        for (line in lines) {
            when {
                line == "#rows" || line == "#stats" || line == "#merges" || line == "#purges" -> section = line
                line.startsWith("#") || line.isBlank() -> Unit
                else -> {
                    val f = line.split('\t')
                    when (section) {
                        "#rows" -> rows += Row(f[0].toLong(), f[1], if (f[2] == "\\N") null else f[2])
                        "#stats" -> stats[f[0].toLong()] =
                            VideoLineStat(f[0].toLong(), f[1].toInt(), f[2].toInt())
                        "#merges" -> merges[f[0].toLong()] = f[1].toLong()
                        "#purges" -> purges += Row(f[0].toLong(), f[1], if (f[2] == "\\N") null else f[2])
                    }
                }
            }
        }
        return Fixture(rows, stats, merges, purges)
    }

    @Test
    fun `夹具规模与裁决快照一致`() {
        val f = fixture()
        assertEquals(1557, f.rows.size)
        assertEquals(1557, f.stats.size)
        assertEquals(147, f.merges.size)
        assertEquals(111, f.purges.size)
    }

    @Test
    fun `每条清退裁决都唯一认领回它裁的那行`() {
        val f = fixture()
        for (p in f.purges) {
            val hit = f.rows.filter { it.title == p.title && it.year == p.year }.map { it.id }
            assertEquals("清退 #${p.id} 《${p.title}》${p.year} 应唯一命中快照里的一行", listOf(p.id), hit)
        }
        val kotlinKeys = RedLinePurgeMigration.PURGES.map { "${it.title}|${it.year ?: "null"}" }.toSet()
        val missing = f.purges
            .map { "${it.title}|${it.year ?: "null"}" }
            .filterNot { it in kotlinKeys }
        assertEquals("快照里的清退没全进 PURGES", emptyList<String>(), missing)
    }

    @Test
    fun `每条并入裁决都按点名表精确落位`() {
        val f = fixture()
        val rows = f.rows.map { DedupVideoRow(it.id, it.title, it.year, null) }
        val merged = mutableSetOf<Long>()
        val landed = mutableMapOf<Long, Long>()
        for (alias in LibraryDedupMigration.ALIASES) {
            val pair = LibraryDedupMigration.resolveAlias(rows, merged, alias, f.stats) ?: continue
            landed[pair.second.id] = pair.first.id
            merged += pair.second.id
        }
        assertEquals(f.merges, landed)
    }

    @Test
    fun `并入的保留方都是剧集形态`() {
        val f = fixture()
        for ((loser, keeper) in f.merges) {
            val maxEp = f.stats[keeper]?.maxEpisode ?: 0
            assertTrue("保留方 #$keeper（领走 #$loser）maxEpisode=$maxEp，不像剧集", maxEp >= 2)
        }
    }

    @Test
    fun `清退与并入两张清单互不相交`() {
        val f = fixture()
        val purgeIds = f.purges.map { it.id }.toSet()
        assertTrue("同一行既被清退又被并掉", purgeIds.intersect(f.merges.keys).isEmpty())
        assertTrue("并入的保留方被同批清退", purgeIds.intersect(f.merges.values.toSet()).isEmpty())
    }
}
