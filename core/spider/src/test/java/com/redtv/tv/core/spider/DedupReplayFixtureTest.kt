package com.redtv.tv.core.spider

import com.redtv.tv.core.common.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DEDUP-FIX 去重盲区的存量回放。夹具是 2026-10-12 从设备真库快照（dev-0128.db，1557 活行）
 * 导出的 306 条相关行走 + 三张候选桶（归一剧名/剥名/简介逐字）+ 固化的 116 对命中清单。
 *
 * 回放口径与线上一致：SQL 只能从这三类桶里捞候选（任何命中对必然共享其中一桶——五个计分项
 * 里 precise/loose/desc 都对应一张桶表，yearSame 与 areaCat 单独凑不够两项），所以桶合并后
 * 组内两两跑 [VideoNormalizer.isSameVideoLoose]，命中集合就是线上会发生的全部合并。
 * 语义矩阵见 DedupLooseTest；这里钉的是"改后的判定在真实库上到底并哪些、放哪些"。
 *
 * 冻结依据：116 对全部逐条目检（同剧变体/缺年孪生）；10 组历史裁定正样本必在、
 * 1377/1530 等"年异都非空+desc 同"的版本对按定稿守卫必不在（与旧行为一致，存量交裁决批次）。
 */
class DedupReplayFixtureTest {

    private data class R(
        val id: Long, val title: String, val year: String?, val area: String?,
        val category: String?, val desc: String?
    )

    private class Fixture(
        val rows: Map<Long, R>,
        val groupLines: Int,
        val groups: List<List<Long>>,
        val golden: List<Pair<Long, Long>>
    ) {
        val hits: List<Pair<Long, Long>> = replay()
        val bucketPairs: Set<Pair<Long, Long>> = buildSet {
            for (g in groups) for (i in g.indices) for (j in i + 1 until g.size) add(pairKey(g[i], g[j]))
        }

        private fun replay(): List<Pair<Long, Long>> {
            val out = mutableListOf<Pair<Long, Long>>()
            for (g in groups) {
                for (i in g.indices) for (j in i + 1 until g.size) {
                    val a = rows.getValue(g[i])
                    val b = rows.getValue(g[j])
                    if (VideoNormalizer.isSameVideoLoose(
                            a.title, a.year, a.area, a.category, a.desc,
                            b.title, b.year, b.area, b.category, b.desc
                        )
                    ) {
                        out += pairKey(g[i], g[j])
                    }
                }
            }
            return out.sortedWith(compareBy({ it.first }, { it.second }))
        }
    }

    private fun fixture(): Fixture {
        val lines = checkNotNull(javaClass.getResourceAsStream("/dedup_replay_fixture.tsv")) {
            "dedup_replay_fixture.tsv 不在测试资源里"
        }.bufferedReader(Charsets.UTF_8).readLines()
        val rows = mutableMapOf<Long, R>()
        val parent = mutableMapOf<Long, Long>()
        var groupLines = 0
        val golden = mutableListOf<Pair<Long, Long>>()
        var section = ""
        fun find(id: Long): Long {
            var r = id
            while (parent[r] != r) r = parent.getValue(r)
            return r
        }
        fun union(a: Long, b: Long) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }
        for (line in lines) {
            when {
                line.startsWith("#") -> section = line.trim()
                line.isBlank() -> Unit
                else -> {
                    val f = line.split('\t')
                    when (section) {
                        "#rows" -> {
                            val r = R(f[0].toLong(), fixtureUnesc(f[1]), fixtureField(f[2]), fixtureField(f[3]), fixtureField(f[4]), fixtureField(f[5]))
                            rows[r.id] = r
                            parent.getOrPut(r.id) { r.id }
                        }
                        "#g_norm", "#g_loose", "#dgroups" -> {
                            groupLines++
                            val ids = f[1].split(',').map { it.toLong() }
                            for (id in ids) parent.getOrPut(id) { id }
                            for (i in 1 until ids.size) union(ids[0], ids[i])
                        }
                        "#hits" -> golden += pairKey(f[0].toLong(), f[1].toLong())
                    }
                }
            }
        }
        val groups = rows.keys.groupBy { find(it) }.values.map { it.sorted() }.filter { it.size >= 2 }
        return Fixture(rows, groupLines, groups, golden.sortedWith(compareBy({ it.first }, { it.second })))
    }

    @Test
    fun `夹具规模与快照一致`() {
        val f = fixture()
        assertEquals("行快照", 306, f.rows.size)
        assertEquals("候选桶行数", 233, f.groupLines)
        assertEquals("合并后组数", 143, f.groups.size)
        assertEquals("固化命中对数", 116, f.golden.size)
    }

    @Test
    fun `七条变体与缺年孪生在回放里全部命中`() {
        val hits = fixture().hits.toSet()
        val must = listOf(
            pairKey(1093, 1628), pairKey(1226, 1632), pairKey(1190, 1635), pairKey(148, 1671),
            pairKey(121, 1679), pairKey(782, 1695), pairKey(680, 1762),
            pairKey(1734, 1735), pairKey(1266, 1735), pairKey(1630, 1631)
        )
        assertEquals("B3 变体与缺年族的命中缺失", emptyList<Pair<Long, Long>>(), must.filterNot { it in hits })
    }

    @Test
    fun `合法并存与版本对在回放里不命中`() {
        val f = fixture()
        val hits = f.hits.toSet()
        val mustNot = listOf(
            pairKey(1377, 1530), pairKey(1336, 1551), pairKey(1036, 1577), pairKey(253, 1575), pairKey(146, 1336)
        )
        for (p in mustNot) {
            assertTrue("$p 应在同一候选桶里，负样本才有意义", p in f.bucketPairs)
            assertFalse("$p 不该被并（年异都非空，与旧行为一致）", p in hits)
        }
    }

    @Test
    fun `全库回放命中集合与固化清单一致`() {
        val f = fixture()
        assertEquals("回放命中与 #hits 固化清单不一致", f.golden, f.hits)
    }
}

private fun pairKey(a: Long, b: Long): Pair<Long, Long> = if (a <= b) a to b else b to a

private fun fixtureField(s: String): String? = if (s == "\\N") null else fixtureUnesc(s)

private fun fixtureUnesc(s: String): String {
    if ('\\' !in s) return s
    val sb = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '\\' && i + 1 < s.length) {
            when (s[i + 1]) {
                '\\' -> { sb.append('\\'); i += 2 }
                't' -> { sb.append('\t'); i += 2 }
                'r' -> { sb.append('\r'); i += 2 }
                'n' -> { sb.append('\n'); i += 2 }
                else -> { sb.append(c); i += 1 }
            }
        } else {
            sb.append(c); i += 1
        }
    }
    return sb.toString()
}
