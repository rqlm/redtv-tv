package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.DedupVideoRow
import com.redtv.tv.core.data.local.VideoLineStat
import com.redtv.tv.core.spider.VideoNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开机一次性把存量"三项两同"重复并成一条。
 *
 * 覆盖升级不会重拷 asset 片库（createFromAsset 只在库文件不存在时生效），
 * 所以老设备只能靠这里补——否则同一部剧挂着两个年份，用户要翻两处才找得全线路。
 */
object LibraryDedupMigration {

    private const val TAG = "LibraryDedup"
    private const val PREFS = "library_dedup"
    private const val KEY_DONE = "merged_version"

    /**
     * 合并口径变了就 +1，让已经跑过的设备再来一轮。
     *
     * 3：一次性守卫挡不住"迁移跑完之后采集才造出来的重复"——《征途2026》是设备在合并完成后
     * 自采的，点名表虽有规则但永不重跑。并成墓碑后 dedup_key 还在，采集端命中即拒收，不会再长回来。
     * 4：2026-10-12 用户对 cms-direct 全量采后的 258 条模糊条目裁决：147 处并入进点名表、
     * 111 条清退进 RedLinePurgeMigration（其中 12 条原本要并入的行，目标同批被裁，改道直退）。
     * 执行顺序同时改成点名先跑——auto-group 的启发式不得抢选人工裁定的保留方。
     */
    private const val VERSION = 4

    /**
     * 三项两同点名补不上的重复：源站把年份拼进剧名（百度源惯于"征途2026"），
     * 归一剧名不同、简介又被各家截成不同长度，判重只能命中"同年"一项。
     * 保留方取片名干净的那条，脏名行并入后留墓碑，线路不丢。
     *
     * v20 起两侧各带年份，三态：null=这一侧不限年份（老条目"征途2026→征途"原样保留）、
     * ""=只认库里没有年份的行、其余=精确相等。同名多代（《苦菜花》2004/2019/2026 在库里
     * 都叫"苦菜花"）只靠归一剧名分不开，认领哪一行全凭年份这三态。
     */
    internal data class Alias(
        val loserTitle: String,
        val keeperTitle: String,
        val loserYear: String? = null,
        val keeperYear: String? = null
    )

    internal val ALIASES = listOf(
        Alias("征途2026", "征途"),
        Alias("征途2026", "征途", "2026", "2026"),  // #1100→#1089 同简介
        Alias("拂晓计划", "渡江", "2026", "2025"),  // #1112→#1144 同剧异题（三野军官潜入南京，人工核）
        Alias("好家伙2016", "好家伙", "2016", "2016"),  // #1153→#863 同简介
        Alias("战旗如画", "战旗如画", "2026", "2025"),  // #1170→#1115 同名
        Alias("风筝 未删减版", "风筝", "2017", "2017"),  // #1178→#94 同简介
        Alias("破晓", "破晓", "2015", "2024"),  // #1195→#477 同名+同简介
        Alias("与狼共舞 2012", "与狼共舞", "2012", "2012"),  // #1206→#312 同简介
        Alias("我们队伍向太阳  2010年", "我们队伍向太阳", "2010", "2010"),  // #1208→#758 同简介
        Alias("再造之恩", "女匪首传奇", "2023", "2017"),  // #1261→#695 同简介
        Alias("潜伏2009", "潜伏", "2009", "2008"),  // #1336→#146 同简介
        Alias("蓝盔特战队", "蓝盔特战队", "2025", "2024"),  // #1340→#1154 同名+同简介
        Alias("英雄2001", "英雄", "2001", "2001"),  // #1342→#1172 同简介
        Alias("代号2016", "代号", "2015", "2016"),  // #1349→#883 同简介
        Alias("黑狐2011", "黑狐", "2011", "2011"),  // #1358→#115 同简介
        Alias("可爱的中国2019", "可爱的中国", "2019", "2019"),  // #1390→#1219 同简介
        Alias("红高粱2014", "红高粱", "2014", "2014"),  // #1392→#958 同简介
        Alias("兵临城下2010", "兵临城下", "2010", "2010"),  // #1440→#428 同简介
        Alias("生死线2009", "生死线", "2009", "2009"),  // #1445→#236 同简介
        Alias("悬崖2012", "悬崖", "2012", "2012"),  // #1480→#131 同简介
        Alias("北平无战事2014", "北平无战事", "2014", "2014"),  // #1482→#173 同简介
        Alias("风声2020", "风声", "2020", "2020"),  // #1486→#623 同简介
        Alias("功勋2021", "功勋", "2021", "2021"),  // #1497→#156 同简介
        Alias("当祖国需要我们的时候", "当祖国需要我们的时候", "2026", "2022"),  // #1498→#1116 同名+同简介
        Alias("刺情", "刺情", "2015", "2025"),  // #1508→#1175 同名
        Alias("西安事变2007", "西安事变", "2007", "2007"),  // #1514→#142 同简介
        Alias("夜幕下的哈尔滨", "夜幕下的哈尔滨", "2008", "1984"),  // #1519→#167 同名+同简介
        Alias("四世同堂85版", "四世同堂", "1985", "1985"),  // #1520→#1260 同简介
        Alias("风声传奇", "风声传奇", "2011", "2010"),  // #1525→#567 同名+同简介
        Alias("英雄虎胆2007", "英雄虎胆2006", "2007", "2006"),  // #1530→#1377 同简介
        Alias("山菊花2009", "山菊花2007", "2009", "2007"),  // #1533→#1362 同简介
        Alias("大捕房", "大捕房", "2011", "2010"),  // #1537→#608 同名+同简介
        Alias("东江英雄刘黑仔", "东江英雄刘黑仔", "2014", "2013"),  // #1540→#177 同名
        Alias("代号九耳犬", "代号九耳犬", "2013", "2012"),  // #1542→#195 同名+同简介
        Alias("姐妹情缘", "姐妹情缘", "2012", "2024"),  // #1543→#1194 同名
        Alias("马迭尔旅馆的枪声", "马迭尔旅馆的枪声", "2011", "2010"),  // #1548→#1298 同名+同简介
        Alias("潜伏2008", "潜伏", "2008", "2008"),  // #1551→#146 同简介
        Alias("铁血刀锋", "铁血刀锋", "2013", "2012"),  // #1552→#123 同名+同简介
        Alias("最后一战 2015", "血色湘西", "2015", "2007"),  // #1559→#26 同简介
        Alias("刀光枪影", "刀光枪影", "2015", "2014"),  // #1563→#456 同名+同简介
        Alias("和平饭店2018", "和平饭店", "2018", "2018"),  // #1565→#625 同简介
        Alias("红色使命", "红色使命2019", "", "2019"),  // #1572→#1192 同简介
        Alias("延安颂", "延安颂", "", "2003"),  // #1576→#1501 空年份+占位简介（「剧情简介暂缺」），同题保留
        Alias("铁道游击队1985", "铁道游击队", "1985", "2005"),  // #1577→#1036 同简介（逐字同 1036）
        Alias("暗战风云", "暗战风云", "2023", "2017"),  // #1583→#734 同名
        Alias("雪豹2010", "雪豹", "2010", "2010"),  // #1593→#112 同简介
        Alias("无悔追踪王志文版", "无悔追踪", "1995", "1995"),  // #1594→#345 同简介
        Alias("旗袍王志文版", "旗袍", "2010", "2010"),  // #1595→#136 同简介
        Alias("将军黄海波版", "将·军", "2010", "2010"),  // #1596→#929 同简介
        Alias("笔墨纸砚", "文房四宝", "2015", "2015"),  // #1597→#1338 同简介
        Alias("兄弟厨子兵", "从军记", "2012", "2011"),  // #1598→#1438 简介前缀（desc 首句「《兄弟厨子兵》：」，与 1438 逐字同）
        Alias("麻雀李易峰版", "麻雀", "2016", "2016"),  // #1602→#492 同简介
        Alias("别无选择钟汉良版", "别无选择", "2010", "2011"),  // #1603→#998 同简介
        Alias("觉醒年代", "觉醒年代", "2019", "2021"),  // #1606→#754 同名
        Alias("叛逆者", "叛逆者", "2020", "2021"),  // #1607→#703 同名
        Alias("幸存者", "幸存者2007", "", "2007"),  // #1608→#1550 同简介
        Alias("决杀2012", "绝杀", "2012", "2012"),  // #1609→#282 同简介
        Alias("铁血将军2016", "铁血将军", "2016", "2016"),  // #1610→#369 同简介
        Alias("伏击2015", "伏击", "2015", "2015"),  // #1612→#486 同简介
        Alias("将·军2010", "将·军", "2010", "2010"),  // #1614→#929 同简介
        Alias("剃刀边缘2017", "剃刀边缘", "2017", "2017"),  // #1615→#583 同简介
        Alias("苦菜花", "苦菜花", "2019", "2004"),  // #1616→#1590 同名
        Alias("拯救者2018", "拯救者", "2018", "2018"),  // #1617→#1359 同简介
        Alias("风筝2017", "风筝", "2017", "2017"),  // #1618→#94 同简介
        Alias("激战2015", "激战", "2015", "2015"),  // #1619→#243 同简介
        Alias("永不消逝的电波2010", "永不消逝的电波", "2010", "2010"),  // #1622→#170 同简介
        Alias("绝路逢生2015", "绝路逢生", "2015", "2015"),  // #1623→#402 同简介
        Alias("一双绣花鞋2003", "一双绣花鞋", "2003", "2003"),  // #1624→#367 同简介
        Alias("抗联敢死队之红雪", "抗联敢死队之红雪", "2008", "2007"),  // #1626→#876 同名
        Alias("战火连天2014", "战火连天", "2014", "2014"),  // #1628→#1093 题名变体（后缀年份）
        Alias("北京以南", "铁马豪情的日子", "", "2023"),  // #1630→#1230 同简介
        Alias("铁马豪情的日子", "铁马豪情的日子", "", "2023"),  // #1631→#1230 同名
        Alias("黎明之前（2011）", "黎明之前", "2010", "2010"),  // #1634→#155 同简介
        Alias("破密2024", "破密", "2024", "2024"),  // #1635→#1190 题名变体（后缀年份）
        Alias("战火兵魂 (2012)", "战火兵魂", "2012", "2012"),  // #1637→#317 同简介
        Alias("战火中的青春", "战火中的青春", "2020", "2023"),  // #1641→#1322 同名
        Alias("地雷战", "地雷战2015", "2015", "2015"),  // #1650→#1541 同简介
        Alias("英雄虎胆", "英雄虎胆2006", "2006", "2006"),  // #1651→#1377 同简介
        Alias("刀影", "刀影", "2014", "2012"),  // #1652→#862 同名+同简介
        Alias("终极使命", "终极使命", "2014", "2016"),  // #1654→#1096 同名+同简介
        Alias("虎踞龙盘", "我爷爷我爸爸", "2007", "2007"),  // #1655→#1408 同简介
        Alias("盗火线", "盗火线2012", "", "2012"),  // #1656→#1450 同简介
        Alias("长河落日", "长河落日", "2026", "2025"),  // #1657→#679 同名+同简介
        Alias("秘杀名单", "秘杀名单", "2012", "2011"),  // #1663→#416 同名+同简介
        Alias("英雄使命 2013", "英雄使命", "2013", "2013"),  // #1665→#906 同简介
        Alias("杀狼花", "杀狼花", "2012", "2011"),  // #1666→#29 同名+同简介
        Alias("红色黎明 战匪", "斩匪", "2012", "2011"),  // #1668→#1371 同简介
        Alias("五星红旗迎风飘扬 (2011)", "五星红旗迎风飘扬", "2011", "2011"),  // #1670→#85 同简介
        Alias("暗算 2006", "暗算", "2006", "2006"),  // #1671→#148 题名变体（空格+年份）
        Alias("红腰鼓 2025", "红腰鼓", "2025", "2019"),  // #1673→#1179 同简介
        Alias("大侠霍元甲", "大侠霍元甲2020", "2020", "2020"),  // #1675→#1496 同简介
        Alias("潜龙", "潜龙", "2018", "2024"),  // #1676→#743 同名
        Alias("潜伏", "潜伏", "2009", "2008"),  // #1677→#146 同名+同简介
        Alias("大宅门", "大宅门1", "2001", "2001"),  // #1678→#1472 同名
        Alias("毒刺 (2010)", "毒刺", "2010", "2010"),  // #1679→#121 题名变体（括号年份）
        Alias("苦菜花", "苦菜花", "2026", "2004"),  // #1691→#1590 同名
        Alias("决战1936", "猎狼刀", "2017", "2019"),  // #1692→#1562 同简介
        Alias("勇者无敌2009", "勇者无敌", "2009", "2009"),  // #1695→#782 题名变体（后缀年份）
        Alias("剿杀令完结", "剿杀令", "1994", "1994"),  // #1702→#1510 同简介
        Alias("日出东方", "日出东方2001国剧", "2001", "2001"),  // #1705→#1578 同简介
        Alias("欢颜", "欢颜2004", "2004", "2004"),  // #1706→#1354 同简介
        Alias("乱世豪情", "乱世豪情", "2017", "2013"),  // #1708→#1152 同名
        Alias("仁者无敌", "仁者无敌", "2007", "2024"),  // #1711→#594 同名+同简介
        Alias("大西南剿匪记", "大西南剿匪记", "2010", "2009"),  // #1712→#417 同名
        Alias("风语", "风语", "2010", "2011"),  // #1713→#386 同名+同简介
        Alias("伟大的长征", "伟大的长征", "2024", "2026"),  // #1718→#1099 同名
        Alias("塬上风云", "塬上风云", "2021", "2026"),  // #1720→#1104 同名+同简介
        Alias("远大前程网络版", "远大前程", "2018", "2018"),  // #1723→#1026 同简介
        Alias("战长沙", "战长沙", "", "2014"),  // #1724→#97 同名+同简介
        Alias("一世牵挂", "一世牵挂", "2011", "2010"),  // #1725→#1478 同名+同简介
        Alias("中国远征军", "中国远征军", "", "2011"),  // #1726→#593 同名+同简介
        Alias("霞光", "霞光", "", "2021"),  // #1728→#686 同名+同简介
        Alias("雪豹", "雪豹", "", "2010"),  // #1729→#112 同名+同简介
        Alias("悬崖", "悬崖", "", "2012"),  // #1730→#131 同名+同简介
        Alias("我们的法兰西岁月", "我们的法兰西岁月", "", "2012"),  // #1731→#280 同名+同简介
        Alias("我的团长我的团", "我的团长我的团", "", "2009"),  // #1732→#237 同名
        Alias("伪装者", "伪装者", "", "2015"),  // #1733→#353 同名+同简介
        Alias("外交风云网络版", "外交风云", "", "2019"),  // #1734→#1266 同简介
        Alias("外交风云", "外交风云", "", "2019"),  // #1735→#1266 同名+同简介
        Alias("三八线", "三八线", "", "2016"),  // #1739→#729 同名+同简介
        Alias("誓言", "誓言", "", "2018"),  // #1741→#600 同名+同简介
        Alias("潜伏", "潜伏", "", "2008"),  // #1742→#146 同名+同简介
        Alias("密查", "密查", "", "2018"),  // #1744→#668 同名+同简介
        Alias("亮剑", "亮剑", "", "2005"),  // #1745→#518 同名
        Alias("黎明之前", "黎明之前", "", "2010"),  // #1746→#155 同名+同简介
        Alias("林海雪原", "林海雪原", "", "2017"),  // #1748→#471 同名+同简介
        Alias("历史的天空", "历史的天空", "", "2004"),  // #1750→#187 同名+同简介
        Alias("决胜", "决胜", "", "2016"),  // #1752→#1039 同名+同简介
        Alias("狙击手", "狙击手2009", "2009", "2009"),  // #1753→#1553 同简介
        Alias("觉醒", "觉醒2019", "2019", "2019"),  // #1754→#1479 同简介
        Alias("红蔷薇网络版", "红蔷薇", "2017", "2017"),  // #1755→#629 同简介
        Alias("红高粱", "红高粱", "", "2014"),  // #1756→#958 同名+同简介
        Alias("河山网络版", "河山", "2019", "2019"),  // #1757→#681 同简介
        Alias("激情燃烧的岁月", "激情燃烧的岁月", "", "2001"),  // #1759→#957 同名+同简介
        Alias("红星照耀中国", "红星照耀中国2016", "", "2016"),  // #1760→#1546 同简介
        Alias("光荣与梦想网络版", "光荣与梦想", "2021", "2021"),  // #1761→#814 同简介
        Alias("光荣时代网络版", "光荣时代", "2019", "2019"),  // #1762→#680 题名变体（网络版后缀）
        Alias("鬼子也疯狂", "鬼子也疯狂", "2021", "2018"),  // #1763→#1360 同名+同简介
        Alias("国士无双黄飞鸿", "国士无双黄飞鸿", "", "2017"),  // #1764→#1545 同名+同简介
        Alias("共产党人刘少奇", "共产党人刘少奇", "2020", "2019"),  // #1765→#712 同名+同简介
        Alias("功勋", "功勋", "", "2021"),  // #1766→#156 同名+同简介
        Alias("风声", "风声", "", "2020"),  // #1767→#623 同名+同简介
        Alias("大宅门", "大宅门1", "", "2001"),  // #1771→#1472 同名+同简介
        Alias("风筝网络版", "风筝", "", "2017"),  // #1772→#94 同简介
        Alias("风筝", "风筝", "", "2017"),  // #1773→#94 同名+同简介
        Alias("春江英雄之秀才遇到兵", "春江英雄之秀才遇到兵", "", "2015"),  // #1774→#436 同名
        Alias("错伏", "错伏", "2014", "2012"),  // #1775→#108 同名+同简介
        Alias("我们队伍向太阳", "我们队伍向太阳", "2024", "2010")  // #1776→#758 同名
    )

    data class Stats(
        val groups: Int = 0,
        val movedLines: Int = 0,
        val droppedLines: Int = 0,
        val replicatedLines: Int = 0,
        val tombstones: Int = 0
    )

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val stats = runCatching {
            withContext(Dispatchers.IO) { merge(AppDatabase.getDatabase(context)) }
        }.onFailure { Log.e(TAG, "片库合并失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(TAG, "片库合并完成：$stats")
    }

    /**
     * 抹掉"跑过了"的记号，下次开机这条重跑一遍。
     *
     * marker 存在 SharedPreferences 里、不跟库文件走：从 U 盘换进一份外来片库时，本机这份
     * "已经跑过 v$VERSION"的记号还留着，新库里的老问题就会原样留着没人管。
     */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_DONE).apply()
    }

    suspend fun merge(db: AppDatabase): Stats {
        val acc = Accumulator()
        db.withTransaction {
            val now = System.currentTimeMillis()
            val rows = db.videoDao().getActiveForDedup()
            val statOf = db.playLineDao().getActiveLineStats().associateBy { it.videoId }
            val merged = HashSet<Long>()
            /* 点名先跑：人工裁定的保留方是权威，不能被 auto-group 的启发式给同一组抢选成另一个主人；
             * 已点名的 loser 也不再进 auto 分组 */
            for (alias in ALIASES) {
                val pair = resolveAlias(rows, merged, alias, statOf) ?: continue
                acc.groups++
                merged += pair.second.id
                mergeOne(db, pair.first, pair.second, statOf, now, acc)
            }
            for (group in groupDuplicates(rows.filter { it.id !in merged })) {
                acc.groups++
                val keeper = pickKeeper(group, statOf)
                for (loser in group.filter { it.id != keeper.id }) {
                    merged += loser.id
                    mergeOne(db, keeper, loser, statOf, now, acc)
                }
            }
        }
        return acc.toStats()
    }

    /** 点名表两边缺一边（或落败方已被上一轮并掉）就不动，避免墓碑数虚报 */
    internal fun resolveAlias(
        rows: List<DedupVideoRow>,
        merged: Set<Long>,
        alias: Alias,
        statOf: Map<Long, VideoLineStat>
    ): Pair<DedupVideoRow, DedupVideoRow>? {
        val loser = rows.singleOrNull {
            it.id !in merged && normEq(it.title, alias.loserTitle) && yearHits(it.year, alias.loserYear)
        } ?: return null
        val keepers = rows.filter {
            it.id !in merged && it.id != loser.id && normEq(it.title, alias.keeperTitle) &&
                yearHits(it.year, alias.keeperYear)
        }
        if (keepers.isEmpty()) return null
        return pickKeeper(keepers, statOf) to loser
    }

    /** 年份三态：null=不限年（老条目），""=只认库内没有年份的行，其余=精确相等 */
    private fun yearHits(rowYear: String?, want: String?): Boolean = when (want) {
        null -> true
        "" -> rowYear.isNullOrEmpty()
        else -> rowYear == want
    }

    private fun normEq(a: String, b: String) = VideoNormalizer.normTitle(a) == VideoNormalizer.normTitle(b)

    private class Accumulator {
        var groups = 0
        var movedLines = 0
        var droppedLines = 0
        var replicatedLines = 0
        var tombstones = 0
        fun toStats() = Stats(groups, movedLines, droppedLines, replicatedLines, tombstones)
    }

    private suspend fun mergeOne(
        db: AppDatabase,
        keeper: DedupVideoRow,
        loser: DedupVideoRow,
        statOf: Map<Long, VideoLineStat>,
        now: Long,
        acc: Accumulator
    ) {
        val keeperEpisodes = statOf[keeper.id]?.maxEpisode ?: 0
        val loserEpisodes = statOf[loser.id]?.maxEpisode ?: 0
        if (keeperEpisodes > 1 && loserEpisodes <= 1) {
            // 电影形态让位给电视剧形态时不搬线：一集都不到的电影线路混进几十集的条目里，看着就像线路坏了
            acc.droppedLines += db.playLineDao().softDeleteAllForVideo(loser.id, now)
        } else {
            acc.movedLines += db.playLineDao().reassignVideo(loser.id, keeper.id, now)
            acc.replicatedLines += db.playLineDao().deleteReplicatedLines(keeper.id)
        }
        db.progressDao().deleteConflicting(loser.id, keeper.id)
        db.progressDao().reassignVideo(loser.id, keeper.id)
        acc.tombstones += db.videoDao().markTombstone(loser.id, now)
        Log.d(TAG, "《${loser.title}》(${loser.year}) 并入《${keeper.title}》(${keeper.year})")
    }

    /** 电视剧形态为先，其次活线路多，再同取更早入库的那条 */
    internal fun pickKeeper(group: List<DedupVideoRow>, statOf: Map<Long, VideoLineStat>): DedupVideoRow =
        group.minWith(
            compareBy<DedupVideoRow> { if ((statOf[it.id]?.maxEpisode ?: 0) > 1) 0 else 1 }
                .thenByDescending { statOf[it.id]?.lineCount ?: 0 }
                .thenBy { it.id }
        )

    /**
     * 并查集分组：判重必有两项相同，而同名或同意简介必居其一（同年+同简介落在简介桶里），
     * 所以只需在"归一剧名桶"和"归一简介桶"内部两两比对，不用全表笛卡尔。
     */
    internal fun groupDuplicates(rows: List<DedupVideoRow>): List<List<DedupVideoRow>> {
        if (rows.size < 2) return emptyList()
        val parent = rows.associate { it.id to it.id }.toMutableMap()
        fun find(id: Long): Long {
            var root = id
            while (parent[root] != root) root = parent[root]!!
            return root
        }
        fun union(a: Long, b: Long) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }

        val byTitle = HashMap<String, MutableList<DedupVideoRow>>()
        val byDesc = HashMap<String, MutableList<DedupVideoRow>>()
        for (r in rows) {
            val t = VideoNormalizer.normTitle(r.title)
            if (t.isNotEmpty()) byTitle.getOrPut(t) { mutableListOf() }.add(r)
            VideoNormalizer.normDesc(r.description)?.let { byDesc.getOrPut(it) { mutableListOf() }.add(r) }
        }
        for (bucket in byTitle.values.toList() + byDesc.values.toList()) {
            for (i in bucket.indices) {
                for (j in i + 1 until bucket.size) {
                    val a = bucket[i]
                    val b = bucket[j]
                    if (VideoNormalizer.isSameVideo(a.title, a.year, a.description, b.title, b.year, b.description)) {
                        union(a.id, b.id)
                    }
                }
            }
        }
        val groups = LinkedHashMap<Long, MutableList<DedupVideoRow>>()
        for (r in rows) groups.getOrPut(find(r.id)) { mutableListOf() }.add(r)
        return groups.values.filter { it.size > 1 }
    }
}
