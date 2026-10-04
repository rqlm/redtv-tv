package com.redtv.tv.core.data

import com.redtv.tv.core.data.local.DedupVideoRow
import com.redtv.tv.core.data.local.VideoLineStat
import com.redtv.tv.core.spider.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryDedupMigrationTest {

    private fun row(id: Long, title: String, year: String? = null, desc: String? = null) =
        DedupVideoRow(id, title, year, desc)

    private fun stat(id: Long, lines: Int, episodes: Int) = VideoLineStat(id, lines, episodes)

    private val longDesc = "抗日战争时期山东枣庄的三个孩子大壮虎子小银因为崇拜飞虎队而成立了小飞虎队"

    @Test
    fun `同名同简介年份不同算同一部`() {
        val groups = LibraryDedupMigration.groupDuplicates(
            listOf(row(1, "刀客家族的女人", "2013", longDesc), row(2, "刀客家族的女人", "2014", longDesc))
        )
        assertEquals(1, groups.size)
        assertEquals(listOf(1L, 2L), groups[0].map { it.id })
    }

    @Test
    fun `只有一项相同不算重复`() {
        val groups = LibraryDedupMigration.groupDuplicates(
            listOf(row(1, "刀客家族的女人", "2013", longDesc), row(2, "刀客家族的女人", "2014", "另一段完全不同的简介讲黄河入汛"))
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `异名但同年同简介也算重复`() {
        val groups = LibraryDedupMigration.groupDuplicates(
            listOf(row(1, "小小飞虎队", "2011", longDesc), row(2, "飞虎队少儿版", "2011", longDesc))
        )
        assertEquals(1, groups.size)
    }

    @Test
    fun `过短简介不参与判重`() {
        val groups = LibraryDedupMigration.groupDuplicates(
            listOf(row(1, "甲", "2011", "暂无简介"), row(2, "乙", "2011", "暂无简介"))
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `重复关系可传递成一组三条`() {
        val groups = LibraryDedupMigration.groupDuplicates(
            listOf(
                row(1, "子夜", "2007", longDesc),
                row(2, "子夜", "2008", longDesc),
                row(3, "子夜", "2009", longDesc)
            )
        )
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].size)
    }

    @Test
    fun `电视剧形态优先于线路更多的电影形态`() {
        val movie = row(1, "小小飞虎队", "2013", longDesc)
        val series = row(2, "小小飞虎队", "2011", longDesc)
        val keeper = LibraryDedupMigration.pickKeeper(
            listOf(movie, series),
            mapOf(1L to stat(1, 5, 1), 2L to stat(2, 2, 28))
        )
        assertEquals(2L, keeper.id)
    }

    @Test
    fun `同形态时保留活线路更多的一条`() {
        val a = row(1, "刀客家族的女人", "2013", longDesc)
        val b = row(2, "刀客家族的女人", "2014", longDesc)
        val keeper = LibraryDedupMigration.pickKeeper(
            listOf(a, b),
            mapOf(1L to stat(1, 3, 44), 2L to stat(2, 2, 44))
        )
        assertEquals(1L, keeper.id)
    }

    @Test
    fun `形态与线路数都相同时保留更早入库的一条`() {
        val a = row(999, "粟裕大将", "2010", longDesc)
        val b = row(1000, "粟裕大将", "2012", longDesc)
        val keeper = LibraryDedupMigration.pickKeeper(
            listOf(b, a),
            mapOf(999L to stat(999, 2, 23), 1000L to stat(1000, 2, 23))
        )
        assertEquals(999L, keeper.id)
    }

    /* ---------- 点名合并（脏名行） ---------- */

    private val zhengtuDesc = "1935年6月川西高原的雪山脚下红一红四方面军历经千难万险在懋功胜利会师会师之后张国焘公然分裂中央"

    @Test
    fun `脏名行三项两同抓不到，只能靠点名表`() {
        val groups = LibraryDedupMigration.groupDuplicates(
            listOf(
                row(1088, "征途2026", "2026", zhengtuDesc),
                row(1089, "征途", "2026", zhengtuDesc + "提出违背革命潮流的南下主张将红军推向生死存亡的边缘")
            )
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `点名表保留片名干净的一条，哪怕它线路更少`() {
        val pair = LibraryDedupMigration.resolveAlias(
            listOf(row(1088, "征途2026", "2026", zhengtuDesc), row(1089, "征途", "2026", zhengtuDesc)),
            emptySet(),
            LibraryDedupMigration.Alias("征途2026", "征途"),
            mapOf(1088L to stat(1088, 70, 10), 1089L to stat(1089, 20, 10))
        )
        assertEquals(1089L, pair?.first?.id)
        assertEquals(1088L, pair?.second?.id)
    }

    @Test
    fun `点名表缺任一边就不动`() {
        val only = listOf(row(1088, "征途2026", "2026", zhengtuDesc))
        val stats = mapOf(1088L to stat(1088, 70, 10))
        assertTrue(LibraryDedupMigration.resolveAlias(only, emptySet(), LibraryDedupMigration.Alias("征途2026", "征途"), stats) == null)
        // 已经被上一轮分组并掉的行不二次点名，否则墓碑数会虚报
        assertTrue(
            LibraryDedupMigration.resolveAlias(
                listOf(row(1088, "征途2026", "2026", zhengtuDesc), row(1089, "征途", "2026", zhengtuDesc)),
                setOf(1088L),
                LibraryDedupMigration.Alias("征途2026", "征途"),
                stats
            ) == null
        )
    }

    @Test
    fun `点名表两边剧名不能相同`() {
        for (alias in LibraryDedupMigration.ALIASES) {
            assertTrue(
                "点名表两边同名等于把行并进自己: $alias",
                VideoNormalizer.normTitle(alias.loserTitle) !=
                    VideoNormalizer.normTitle(alias.keeperTitle)
            )
        }
    }
}
