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

    /**
     * 同名多代的行（《苦菜花》2004/2019/2026 在库里都叫"苦菜花"）只靠剧名分不开：
     * 两侧年份必须各带、且不同，否则单条点名会把新一代误认成老一辈，方向并反或并错人。
     * 老条目 Alias("征途2026", "征途") 两边剧名本来就不同，不受这条约束。
     */
    @Test
    fun `两边剧名相同时年份必须分得开`() {
        for (alias in LibraryDedupMigration.ALIASES) {
            if (VideoNormalizer.normTitle(alias.loserTitle) != VideoNormalizer.normTitle(alias.keeperTitle)) continue
            assertTrue(
                "同名两侧必须各带年份且不同: $alias",
                alias.loserYear != null && alias.keeperYear != null && alias.loserYear != alias.keeperYear
            )
        }
    }

    /* ---------- 年份三态（v20：同名多代与空年） ---------- */

    @Test
    fun `同名多代按年份各领各的`() {
        val rows = listOf(
            row(1590, "苦菜花", "2004"), row(1616, "苦菜花", "2019"), row(1691, "苦菜花", "2026")
        )
        val stats = mapOf(
            1590L to stat(1590, 40, 20), 1616L to stat(1616, 117, 39), 1691L to stat(1691, 117, 39)
        )
        val pair = LibraryDedupMigration.resolveAlias(
            rows, emptySet(),
            LibraryDedupMigration.Alias("苦菜花", "苦菜花", "2019", "2004"), stats
        )
        assertEquals(1616L, pair?.second?.id)
        assertEquals(1590L, pair?.first?.id)
    }

    @Test
    fun `领走过一代之后下一代数还在原地`() {
        val rows = listOf(
            row(1590, "苦菜花", "2004"), row(1616, "苦菜花", "2019"), row(1691, "苦菜花", "2026")
        )
        val stats = mapOf(
            1590L to stat(1590, 40, 20), 1616L to stat(1616, 117, 39), 1691L to stat(1691, 117, 39)
        )
        val pair = LibraryDedupMigration.resolveAlias(
            rows, setOf(1616L),
            LibraryDedupMigration.Alias("苦菜花", "苦菜花", "2026", "2004"), stats
        )
        assertEquals(1691L, pair?.second?.id)
        assertEquals(1590L, pair?.first?.id)
    }

    @Test
    fun `年份对不上就不动`() {
        val rows = listOf(row(1590, "苦菜花", "2004"))
        val stats = mapOf(1590L to stat(1590, 40, 20))
        assertTrue(
            LibraryDedupMigration.resolveAlias(
                rows, emptySet(),
                LibraryDedupMigration.Alias("苦菜花", "苦菜花", "2019", "2004"), stats
            ) == null
        )
    }

    @Test
    fun `空年落败方只认没有年份的那行`() {
        val rows = listOf(
            row(1192, "红色使命2019", "2019"), row(1572, "红色使命", null), row(1573, "红色使命", "2026")
        )
        val stats = mapOf(
            1192L to stat(1192, 672, 42), 1572L to stat(1572, 84, 42), 1573L to stat(1573, 50, 30)
        )
        val pair = LibraryDedupMigration.resolveAlias(
            rows, emptySet(),
            LibraryDedupMigration.Alias("红色使命", "红色使命2019", "", "2019"), stats
        )
        assertEquals(1572L, pair?.second?.id)
        assertEquals(1192L, pair?.first?.id)
    }

    @Test
    fun `点名表 148 条且首条是不限年份的老条目`() {
        assertEquals(148, LibraryDedupMigration.ALIASES.size)
        assertEquals(LibraryDedupMigration.Alias("征途2026", "征途"), LibraryDedupMigration.ALIASES.first())
    }
}
