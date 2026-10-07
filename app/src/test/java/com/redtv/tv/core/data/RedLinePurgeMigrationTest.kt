package com.redtv.tv.core.data

import com.redtv.tv.core.spider.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清退/回滚表是手抄进代码的裁决结果，抄错就会在开机时静默删掉或捞回一部片 */
class RedLinePurgeMigrationTest {

    private fun key(entry: RedLinePurgeMigration.Entry) = "${entry.title}|${entry.year}"

    @Test
    fun `两张表各自无重复键`() {
        val purged = RedLinePurgeMigration.PURGES.map(::key)
        val restored = RedLinePurgeMigration.RESTORES.map(::key)
        assertEquals(purged.size, purged.distinct().size)
        assertEquals(restored.size, restored.distinct().size)
    }

    @Test
    fun `一部片不可能既被退回又被清退`() {
        val purged = RedLinePurgeMigration.PURGES.map(::key).toSet()
        val restored = RedLinePurgeMigration.RESTORES.map(::key).toSet()
        assertTrue(purged.intersect(restored).isEmpty())
    }

    @Test
    fun `每轮裁决的条目都要落在其中一张表里`() {
        // v1 判退 16 部（v2 退回 8 部、维持 8 部），v3 越界审查加 3 部，v4 边缘条目简介全审再加 3 部，
        // v5 活条目全量简介审再加 19 部，v6 ②③桶人工确认再加 24 部，v7 采后复查补漏 1 部，
        // v8 设备自采九条逐条读简介再退 2 部，v9 源站赛事录像再退 3 条，v10 源站古装短剧再退 1 条，
        // v11 预置库存量按 v6 口径补退 1 部，v13 用户点名再退 1 部，
        // v15 无源可播（百度 JPEG 幻灯片、跨站补线无解）再退 1 部
        assertEquals(75, RedLinePurgeMigration.PURGES.size + RedLinePurgeMigration.RESTORES.size)
    }

    @Test
    fun `年份是四位数字`() {
        for (entry in RedLinePurgeMigration.PURGES + RedLinePurgeMigration.RESTORES) {
            assertTrue("${entry.title} 年份异常: ${entry.year}", Regex("\\d{4}").matches(entry.year))
        }
    }

    /** 两部迁移都是开机顺序跑，同一条目既被清退又被校正分类说明表抄串了 */
    @Test
    fun `清退表与分类校正表不相交`() {
        val purged = (RedLinePurgeMigration.PURGES + RedLinePurgeMigration.RESTORES).map(::key).toSet()
        val fixed = CategoryFixMigration.FIXES.map { "${it.title}|${it.year}" }.toSet()
        assertTrue(purged.intersect(fixed).isEmpty())
    }

    /**
     * 墓碑只按"标题+年份"拦，源站换个年份回带同一部剧就会当成新行收进来（实测过：川岛芳子墓碑 1990、
     * 来件 1989；螳螂墓碑 1978、来件 2011）。所以每条清退裁决都得显式表态：要么进永久黑名单，
     * 要么记进下面的豁免名单写清为什么不用进。新加 PURGES 条目时这条测试会挡住"只退不拦"的半成品。
     */
    @Test
    fun `每条清退裁决都对得上拒采依据`() {
        val uncovered = RedLinePurgeMigration.PURGES
            .filter { !VideoNormalizer.isBlacklisted(it.title) }
            .map(::key)
        val missing = uncovered - NOT_BLACKLISTED
        assertTrue("清退了但既没进黑名单也没说明理由: $missing", missing.isEmpty())

        val stale = NOT_BLACKLISTED.toSet() - uncovered.toSet()
        assertTrue("这些条目其实已在黑名单里，别再挂在豁免名单上: $stale", stale.isEmpty())
    }

    /** 黑名单里的 `^X$` 锚定项必须对应一条清退裁决，防止改表时漏字或留下没人认领的锚 */
    @Test
    fun `黑名单的锚定项都出得自清退表`() {
        val anchored = VideoNormalizer.TITLE_BLACKLIST.pattern
            .split('|')
            .filter { it.startsWith("^") && it.endsWith("$") }
            .map { it.removeSurrounding("^", "$") }
        val purged = RedLinePurgeMigration.PURGES.map { it.title }.toSet()
        val orphans = anchored.filterNot { it in purged || it in PRE_MIGRATION_ANCHORS }
        assertTrue("锚定项没被清退表点名: $orphans", orphans.isEmpty())
    }

    /** 有意不进黑名单的清退条目：进了会连坐别的红色剧，拦它靠的是别的依据 */
    private val NOT_BLACKLISTED = setOf(
        "替身|2026",                    // 片单里有一部真《替身》(1943 哈尔滨地下斗争)，不能拿剧名连坐；
                                        // 拦它靠"近未来"体裁词 + 墓碑，见 VideoNormalizer.NEGATIVE_TITLE
        /* v9 源站赛事录像：赛事名逐日变化，抄进标题黑名单只能拦住这一场，
         * 拦后续靠 SPORT_TITLE 那份只作用于标题的赛事词表 */
        "10月2日25-26赛季贵州村超国际足球赛第2轮南昌满天星足球队VS柬埔寨四季花明星足球队|2026",
        "10月1日25-26赛季贵州村超国际足球赛山东科技大学中邦国际足球队VS南昌满天星足球队|2026",
        "9月30日25-26赛季贵州村超国际足球赛南昌满天星足球队VS贵阳红润·林城足球队|2026",
        /* v10 源站古装短剧：同族标题换后缀就会重新上架，抄整名进黑名单拦不住下一部，
         * 拦后续靠 NEGATIVE_TITLE 的"和离"体裁词 + "大将(?!军)" */
        "携女和离，我转身嫁给大将军|2026",
        /* v15 无源可播：退它不是因为内容越界，而是百度源只给 JPEG 幻灯片、五道闸门的跨站补线也找不到别家。
         * 剧名进黑名单会连坐片库里的活条目《中国远征军》(2011)；拦后续靠墓碑（同名同年命中即永久拒收），
         * 代价是将来真出现可播的 2005 版也进不来——用户裁决清退时已知并接受 */
        "中国远征军|2005"
    )

    /** 清退表之前（H4/大清退时代）就写进黑名单的锚定项，那时还没有这张表可对照 */
    private val PRE_MIGRATION_ANCHORS = setOf(
        "桥"                            // 南斯拉夫电影《桥》，境外片
    )
}
