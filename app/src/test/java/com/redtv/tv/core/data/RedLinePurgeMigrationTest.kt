package com.redtv.tv.core.data

import com.redtv.tv.core.data.local.TitleYear
import com.redtv.tv.core.spider.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清退/回滚表是手抄进代码的裁决结果，抄错就会在开机时静默删掉或捞回一部片 */
class RedLinePurgeMigrationTest {

    private fun key(entry: TitleYear) = "${entry.title}|${entry.year}"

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

    /**
     * 2026-10-11 用户逐个放行被裸母名连坐的 5 部里的 3 部墓碑：它们从清退表挪进回活表，
     * 老设备与预置库里的行要一起回活。另 2 部（大染坊续已活、闯关东2 从未入库）不在表内，
     * 放行的效果是黑名单不再挡它们，由采集/回填自己决定进不进得来。
     */
    @Test
    fun `放行的三部从清退表挪进回活表`() {
        val released = listOf(
            "侦探成旭之千年迷局|2008", "侦探成旭之龙城岁月|2008", "闯关东前传|2013"
        )
        val purged = RedLinePurgeMigration.PURGES.map(::key).toSet()
        val restored = RedLinePurgeMigration.RESTORES.map(::key).toSet()
        for (entry in released) {
            assertTrue("$entry 仍挂在清退表上", entry !in purged)
            assertTrue("$entry 没进回活表", entry in restored)
        }
    }

    /**
     * 2026-10-19 用户原话"穿书末世我靠系统囤货逆袭第四季 清退"。这一条和 v16 那三部同型：
     * 行只存在于设备自采库里，预置片库没有它，所以 asset 侧无可改，全靠开机迁移认领设备行
     */
    @Test
    fun `v21 用户点名的囤货短剧在清退表里`() {
        assertTrue(
            "《穿书末世我靠系统囤货逆袭第四季》(2026) 没进清退表",
            "穿书末世我靠系统囤货逆袭第四季|2026" in RedLinePurgeMigration.PURGES.map(::key)
        )
    }

    @Test
    fun `每轮裁决的条目都要落在其中一张表里`() {
        // v1 判退 16 部（v2 退回 8 部、维持 8 部），v3 越界审查加 3 部，v4 边缘条目简介全审再加 3 部，
        // v5 活条目全量简介审再加 19 部，v6 ②③桶人工确认再加 24 部，v7 采后复查补漏 1 部，
        // v8 设备自采九条逐条读简介再退 2 部，v9 源站赛事录像再退 3 条，v10 源站古装短剧再退 1 条，
        // v11 预置库存量按 v6 口径补退 1 部，v13 用户点名再退 1 部，
        // v15 无源可播（百度 JPEG 幻灯片、跨站补线无解）再退 1 部，
        // v16 用户逐条看过详情页判死的源站网文短剧再退 3 部，
        // v17 用户原话"重复的删"再退 3 条（同一部剧被源站换了假年份又收一遍），
        // v18 空简介回填与打包线改号不退库、不计数，v19 放行 3 部墓碑从清退表挪进回活表、计数不变，
        // v20 用户 2026-10-12 裁决 258 条：清退表 +111（其中 12 条并入目标被同批裁掉、改道直退），
        // v21 用户 2026-10-19 点名 1 部网文囤货短剧：清退表 +1
        assertEquals(193, RedLinePurgeMigration.PURGES.size + RedLinePurgeMigration.RESTORES.size)
    }

    @Test
    fun `年份要么是四位数字要么为空`() {
        // v20 批里 5 条待清条目在库内本就没有年份，Entry.year 放宽为 String?；
        // 但回活表不接受空年份——回滚是按墓碑身上的年份认领线路的
        for (entry in RedLinePurgeMigration.RESTORES) {
            assertTrue("回活条目的年份不能为空: ${entry.title}", entry.year != null)
        }
        for (entry in RedLinePurgeMigration.PURGES + RedLinePurgeMigration.RESTORES) {
            val year = entry.year ?: continue
            assertTrue("${entry.title} 年份异常: $year", Regex("\\d{4}").matches(year))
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
        val orphans = anchored.filterNot {
            it in purged || it in PRE_MIGRATION_ANCHORS || it in TOMBSTONE_ANCHORS || it in NARROWING_ANCHORS
        }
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
        /* v16 用户判死的三部网文短剧：抄整名进黑名单拦不住下一部同族（v10 已经吃过这个亏），
         * 拦后续靠 NEGATIVE_TITLE 的体裁词——王妃 / 禁军统领 / 修仙。
         * 另外两个更顺手的词被否掉了："闺秀"在豆瓣总表《边城》《天涯咫尺》的简介里在用，
         * "禁军"在《川西大决战》简介里在用，黑名单连简介一起查，收了就连坐真红色剧 */
        "摄政王的逗比特工王妃不好惹|2026",
        "我从闺秀做到禁军统领|2026",
        "物理超度修仙界|2026",
        /* v21 用户 2026-10-19 点名的囤货短剧：与 v16 同判，抄整名进黑名单拦不住下一部同族，
         * 拦后续靠 NEGATIVE_TITLE 的体裁词——穿书 / 末世 / 囤货。
         * 同批另核两个候选："系统"在 5 条活条目简介（古城谍影/特殊使命/决杀/誓言/谍战之特殊较量）
         * 和 2 条总表简介（谍战之特殊较量/无懈可击）里是真文案，黑名单连简介一起查，收了就连坐；
         * "逆袭"五处语料今天零命中，但它是普通叙事动词、不是体裁自陈，不值这个风险 */
        "穿书末世我靠系统囤货逆袭第四季|2026",
        /* v15 无源可播：退它不是因为内容越界，而是百度源只给 JPEG 幻灯片、五道闸门的跨站补线也找不到别家。
         * 剧名进黑名单会连坐片库里的活条目《中国远征军》(2011)；拦后续靠墓碑（同名同年命中即永久拒收），
         * 代价是将来真出现可播的 2005 版也进不来——用户裁决清退时已知并接受 */
        "中国远征军|2005",
        /* v17 源站换个假年份把同一部剧又收一遍的三条。剧名一律不能进黑名单：
         * 库里那条年份正确、带完整简介的活条目与它同名（《一触即发》2012/《绝路逢生》2015/《惊蛰》2017），
         * 进了就把真条目一起挡在采集门外。拦后续靠墓碑同名同年；
         * 假年再换一个还能再进来，那是三项两同在"一方简介为空"只剩一项相同时的口径洞，另案处理 */
        "一触即发|2024",
        "绝路逢生|2025",
        "惊蛰|2024",
        "慈禧外传|1986",
        "浴血困牛山|2025",
        "盗梦特工|2026",
        "水乡春晓|2026",
        "封神第二部：战火西岐|2025",
        "吐口唾沫是个钉|2026",
        "游击神兵|2005",
        "焦裕禄|2012",
        "飞越中原|2022",
        "反恐特战队|2015",
        "谍战深海|2012",
        "密战2009|2009",
        "情深深雨濛濛|2001",
        "我们这十年|2022",
        "胡同|2022",
        "火蓝刀锋|2012",
        "金钗谍影|2015",
        "同学两亿岁|2018",
        "象牙山的好人们|2024",
        "阿麦从军|2024",
        "遍地阳光|2013",
        "国家行动|2009",
        "特工任务|2023",
        "聪明的顺溜|2015",
        "蓝军出击|2020",
        "最美的乡村|2020",
        "谷文昌|2020",
        "太行赤子|2018",
        "山海情|2021",
        "维和步兵营|2017",
        "危情24小时|2005",
        "红旗渠|2021",
        "雪豹突击队之特战枪王|2021",
        "黄文秀|2021",
        "特战行动|2022",
        "库尔班大叔和他的子孙们|2023",
        "反恐特战队之天狼|2019",
        "反恐特战队之猎影|2017",
        "知青|2012",
        "青橙芒果咖啡|2016",
        "深宫谍影|2012",
        "特战荣耀|2022",
        "请跟我走|2009",
        "无名的功勋|1999",
        "少年特工|1992",
        "谢文东第四季|2016",
        "谢文东第三季|2014",
        "谢文东第二季|2014",
        "谢文东第一季|2014",
        "至高利益|2004",
        "猴娃|1993",
        "智慧风暴|2005",
        "突出重围|2000",
        "党员马大姐|2002",
        "鹰隼大队|2009",
        "五星红旗迎风飘扬2|2012",
        "医学调查|2005",
        "天啸|2008",
        "陆军特战队|2005",
        "娘要嫁人|2013",
        "风筝奇缘|2004",
        "今天是个好日子2001|2001",
        "天敌|2010",
        "世纪突击|2003",
        "雪豹行动|2011",
        "号手就位|2021",
        "欢乐元帅|2012",
        "历史转折中的邓小平|2014",
        "海棠依旧|2004",
        "谍海追踪|2019",
        "特工古德曼|2026",
        "谁主中原|2005",
        "永乐英雄儿女|2005",
        "开创盛世|2006",
        "难忘岁月——红旗渠的故事|1998",
        "我本英雄|2009",
        "右玉和她的县委书记们|2018",
        "这个家丁路子野|2023",
        "命运|2010",
        "血战到底2006|2006",
        "山楂树之恋2010|2010",
        "高山清渠|2022",
        "七三一|2014",
        "亚太战争审判|2020",
        "雪豹特战|2022",
        "特工任务2023|2023",
        "灿若星河|2024",
        "大明太子府风云|2010",
        "君是慕容卿似花|2023",
        "长征，青春的会师|2026",
        "狐族公主的乱世基建|2026",
        "异界魔女带娃建国|2026",
        "逆江湖！第三季|2026",
        "嫁给雪豹叔侄，我和发小制霸兽世|2026",
        "谢文东4：风云再起之再战江湖|2016",
        "风云再起|2014",
        "谢文东|2014",
        "沃野飘香|2010",
        "天狗|2006",
        "间谍夫妇今天又又又撞任务了|2023",
        "我的老婆是特工|2023",
        "特工千金归来|2023",
        "纠缠不休，潜伏别乱来|2023",
        "同学两亿岁|null",
        "山海情|null",
        "情深深雨濛濛|null",
        "那些年，我们正年轻|2018",
        "蓝军出击网络版|2020",
        "历史转折中的邓小平|null",
        "号手就位网络版|2021",
        "反恐特战队之猎影|null"
    )

    /** 清退表之前（H4/大清退时代）就写进黑名单的锚定项，那时还没有这张表可对照 */
    private val PRE_MIGRATION_ANCHORS = setOf(
        "桥"                            // 南斯拉夫电影《桥》，境外片
    )

    /**
     * F3 防回采点名的四个锚：它们对应的墓碑是离线写进预置库的，不经这一轮迁移表，
     * 所以不在 PURGES 里。"这几条真是库里的墓碑""这几条真被黑名单判死""短名不锚会连坐谁"
     * 三条依据都由 RedLineWordCollateralTest 对着真实片库断言，不靠这里的手工名单背书。
     */
    private val TOMBSTONE_ANCHORS = setOf(
        "四渡",                         // 不锚会杀掉《伟大的转折》简介里的"四渡赤水"
        "熔城",
        "醒来2026",
        "辛亥革命"                       // 不锚会杀掉 5 条活条目简介（喋血边城/烈火永生/兄弟英雄…）
    )

    /**
     * 第三类锚：它不对应任何一部被清退或点名的片，锚纯粹是为了把历史遗留的**裸词**收敉回整名。
     * "血战到底"当年只核过库内标题（零命中就收了），而片单里《川军团血战到底》正是被它挡掉的那部——
     * 采集目标不在审计语料里，这类连坐当时看不见。今天片单和预置库都没有一部题名就叫《血战到底》的片，
     * 裸词只剩代价。收敉后的连坐实况由 RedLineWordCollateralTest 的"片单标题"维度钉，不靠这条名单背书。
     */
    private val NARROWING_ANCHORS = setOf(
        "血战到底"
    )
}
