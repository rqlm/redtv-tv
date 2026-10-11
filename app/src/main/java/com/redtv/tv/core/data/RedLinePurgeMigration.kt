package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.spider.EpisodeNaming
import com.redtv.tv.core.spider.SINGLE_EPISODE_EXEMPT_YEAR
import com.redtv.tv.core.spider.SynopsisGate
import com.redtv.tv.core.spider.VideoNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 红线清退的落地与回滚：豆瓣类型标签里一个红色词都没有的存量条目退库，误退的再按简介证据捞回。
 *
 * 判据走过三步：v1 只看"类型标签全灰"就退了 16 部；用户随后给了带**全量剧情简介**的总表，
 * 重判发现其中 8 部简介里满是日军/八路军/特高课这类硬信号——标签灰只是因为豆瓣没人给它打战争标签。
 * 于是 v2 把这 8 部退回，其余 8 部（民国探案、悬疑年代戏、只有"革命"一个孤词）维持清退——
 * 其中 2 部《侦探成旭》系列于 v19 获用户放行（连坐，不是越界），已挪进回活表。
 * v3 又对预置库过了一遍简介全量审，捞出 3 部标签带着红色词、简介里却半点战争背景都没有的越界剧。
 * v4 审的是"库内简介缺失/极短"那批边缘条目——分类值全在七个红色类内（按分类一刀命中 0 条），
 * 只能拿豆瓣全量简介逐条读：通篇挑不出敌人实体词和革命词的退库，简介本来就空的（源站"暂无简介"）
 * 加上片单外、单集形态，同样按"无红色证据"退。
 * v5 把同一套简介证据筛跑在**全部 973 条活条目**上（不再只挑短简介），落出 68 条零信号候选逐条通读：
 * 豆瓣简介通篇是言情/家族恩怨/商战/宅斗/探案/当代涉案/土匪的退库；简介是开机通稿、读不出剧情的
 * 一律不动——简介缺失不等于非红色，退了就是永久拒采，误伤真抗战剧比留一条灰片贵。
 * v6 是用户对②③两桶的人工裁决：当代军旅（戏里没有战事）、近代反侵略/旧民主主义、被拍成偶像翻拍或
 * 情感戏的抗战题材，全部退库；只留下敌方实体词与战斗主线同时在场的那几条。
 * v7 是采后复查补的一刀：全源重采新增的《替身》(2026) 是"近未来 AI 家庭代管系统"科幻短剧，
 * 撞了片单里那部 1943 哈尔滨地下斗争剧的名字。同名异物简介闸门只在全零重合时才拒，它跟豆瓣简介
 * 还重合上"情感""内部"两个词，就漏了进来。片单里有真《替身》，所以不动标题黑名单，改用简介体裁词拦。
 * v8 是设备自采的九条新增逐条过简介后的两刀：《川岛芳子》(1989) 是汉奸本人的传记片、全片没有革命
 * 主线，而且是 98 分钟电影（09-27 已裁决电影条目不要）；《黎明》(2012) 通篇兄弟情变与情感纠葛，
 * 一个敌人实体都挑不出来，与 v1 维持清退的《黎明追剿》同型。两者都在豆瓣总表里，但"在片单"不是保留理由。
 * v9 退的是三条源站赛事录像："贵州村超"足球赛被当成 vod 发布，标题里的"南昌满天星足球队"撞上
 * 革命历史的"南昌"关键词，简介又是"暂无简介"，三道闸门一道都没拦住。赛事标题逐日变化，逐条进标题
 * 黑名单没有意义，真正的拦截靠 SPORT_TITLE 的赛事词；这张表只负责把已经爬到设备上的清掉。
 * v10 退的是一条源站古装短剧：《携女和离，我转身嫁给大将军》(2026) 简介为空，靠"大将军"里的"大将"
 * 命中革命历史。同族标题会换着后缀反复上架，所以两处都收紧了分类器（"大将"排除"大将军"、加"和离"体裁词）。
 * v11 退的是预置库里的《护国大将军》(2011)：简介 121 字通篇辛亥革命、袁世凯刺杀宋教仁、挫败二次革命，
 * 零敌方实体词、零革命根据地词，与 v6 人工裁决退掉的《护国军魂传奇》《龙之战》《末代皇帝传奇》同桶。
 * 它在豆瓣片单里，但"在片单"不是保留理由；分类器早已因"大将(?!军)"不再回采它，这一刀清的是存量行。
 *
 * 走墓碑而不是物理删：dedup_key 还在，采集端命中即永久拒绝，不会下轮又爬回来。
 * v12 不动片单，只归一墓碑口径：预置库里漏了 1 行 deleted=1 却 status=1（离线改库时只写了 deleted），
 * 另有 14 部墓碑名下挂着 26 条活线路（旧版回源重建没按 video.deleted 过滤）。两者都不影响出卡片
 * （卡片查询同时卡 status=1 与 deleted=0），但会让"按 status=0 数墓碑"和线路统计对不上账。
 *
 * v13 是三件事一起，前两件是点名的，第三件是口径：
 * ① 《乱世三美人》(1988)——简介自陈"以三位风尘女子的爱情故事为主线"，抗日战争只是"地处大后方的山城"
 * 这层背景，与 v5 退掉的《烽火佳人》《黎明追剿》同型，依据同时进标题黑名单。
 * ② 赛事录像改成按词表扫标题兜底清退。赛事名逐日变化（"10月2日……第2轮……VS……"），抄进按标题+年份
 * 的清单只能拦住已经见过的那一场。清扫复用 VideoNormalizer 闸门那份 SPORT_TITLE，不在 SQL 里抄第二遍，
 * 否则两处口径迟早各自漂移，漏扫的录像会一直挂在设备上。
 * ③ 用户口径"我要的是电视剧，只有一集的肯定不是，2026 年及以后除外"：预置库 56 部单集条目按同一把尺
 * 清退 55 部，唯一豁免《孤雁》(2026)。这批不是丢内容——56 部里 20 部的同名剧集版已在库里且年份不同
 * （《跨过鸭绿江》单集行标 2021、40 集行标 2020），其余本就是老电影。采集/回填写库侧由
 * rejectsSingleEpisode 拦住下一轮。
 *
 * v14 清退即清痕迹：进度行只要挂在已清退/已下架的条目上，读路径(getBriefByIds 卡 status=1 AND
 * deleted=0)就永远带它不回首页，用户看到的是"历史记录没了"却点不回去。用户裁决"只清痕迹，不恢复片子"，
 * 所以这里删掉这些行；一条 SQL 按墓碑口径扫，本轮新退的和 v1~v13 遗留的一并收，活条目的进度不碰。
 * 预置库的进度表本来就是 0 行，这一刀只落在已经看过片的设备上。
 *
 * v15 退的是《中国远征军》(2005)：它不是越界，是**无源可播**——百度源把 128 集全压成每帧 2 秒的 JPEG
 * 幻灯片（实拉播放表：`#EXT-X-TARGETDURATION:2` + 段名 `index0.jpeg`），播放器拿到的是图片序列。
 * v0.4.47 的跨站补线跑过五道闸门仍无解，用户裁决清退。同批另 5 部（松花江上1947/兵临城下1964/狼烟1990/
 * 太行山上2005/江姐2002）在 v13 单集形态清扫时已退成墓碑，本轮只剩这一条活口。
 * 剧名不进黑名单：同名 2011 版是片库里的活条目，连坐会把它也挡在采集门外；拦后续靠墓碑本身
 * （dedup_key=归一剧名|年份，同名同年命中即永久拒收），代价是将来真出现可播的 2005 版也进不来。
 *
 * v16 是雷电设备本轮自采的三条，用户逐条看过详情页后原话判死："一看名称就知道不是我要的"、
 * "再看介绍什么修仙星球、凌霄神宫一看就知道不是我要的"。三部都是 2026 年的源站网文短剧，
 * 全部只在设备上（预置片库逐条 LIKE 查无，所以这一版不动 asset 库），拦后续靠
 * VideoNormalizer.NEGATIVE_TITLE 的三个体裁词（王妃/禁军统领/修仙），连坐核查见那里。
 * 三条进门的路径各不相同：《摄政王的逗比特工王妃不好惹》是标题里的"特工"直接命中谍战；
 * 《我从闺秀做到禁军统领》只能出自简介兜底或当时更宽的词表——"来源分类名"这条路今天并不存在
 * （源响应里没有 type_1 这个键，一级判定吃的是恒空的分类名，见 CmsFetcher 的注释），
 * 而它现在被 NEGATIVE_TITLE 里的"禁军统领"挡在门外；
 * 《物理超度修仙界》是简介里的"地球远征军"撞上抗战兜底词——这个词库内有 12 条真抗战剧正当在用，
 * 收紧它等于把滇西/怒江/国际大营救一起挡在门外，所以只能从体裁词这一层拦。
 *
 * v17 是两件事，都是用户原话点名的。
 * 一是"重复的删"：《一触即发》2024[199]、《绝路逢生》2025[401]、《惊蛰》2024[683] 不是另一部剧，
 * 是同一部剧被源站换个假年份又收了一遍——库里已经有年份正确、带完整简介的那条（2012/2015/2017）。
 * 它们绕过三项两同判重的原因很具体：标题同、年份不同、来件简介是"暂无简介"（归一后不足 20 字，
 * 按口径不计入"相同"），三项只剩一项同。剧名不能进黑名单（会连坐那条正确年份的活条目），
 * 拦后续靠墓碑；假年换一次就再收一条的窟窿是判重口径问题，另案处理。
 * 二是"影视名称带有 预告片 的全部过滤掉，不要"：预置库按标题 LIKE 查，活条目 0 条、
 * 墓碑 1 条（八面埋伏2026（预告片），v17 的黑名单段已按前缀锚钉住），所以这一版 asset 库只退上面那三条，
 * 预告物料靠 VideoNormalizer.TRAILER_TITLE 这道只作用标题的新闸门挡后续、并在设备上扫存量。
 *
 * v18 两件事，都不是"退库"：
 * 一是用户原话"简介为空直接不要"——闸门侧新增 SynopsisGate.rejectsBlankSynopsis 挡后续新建条目；
 * 存量按用户裁夺**"按总表回填这 20 条空简介"**处理：预置库那 20 条（19 条"暂无简介" + 1 条空字段）
 * 逐条查过，全部在豆瓣片单上有名、简介总表里有同名条目的完整简介（84~300 字）——它们是
 * 《我的团长我的团》《江姐》《敌后武工队》这类真红色剧，空的那部分是源站没货不是片子有问题，
 * 所以退回它们自己的简介而不是退库。回填只碰"空/占位"的行，已有简介一个字不动。
 * 二是用户原话"一行20集导致集数口径失真 这个要想办法解决"——整块打包线（每行"第21-40集"那种）
 * 改按范围右端编号，纯数据修复、无退库：预置库实测只有 5 部受影响，其中 3 部的徽章数被修正
 * （我是传奇 4→101、仁者无敌 3→80、抉择 2→66），另 2 部本来就有逐集线路块托底，MAX 不变。
 *
 * 覆盖升级不重拷 asset 片库，所以上面两项修复也各写进了 asset 库一份；老设备靠这里的 sweep 补——
 * 清退按标题+年份定位，改号和回填都按当前值比对再写，重跑幂等。
 *
 * v19 是用户 2026-10-11 对"被裸母名连坐的 5 部"的放行令（原话"全放吧"，5 部全在豆瓣片单里）：
 * 侦探成旭之千年迷局 / 侦探成旭之龙城岁月 / 大染坊续 / 闯关东2 / 闯关东前传。
 * 它们不是越界条目——是黑名单里没锚的"闯关东""大染坊"把同族续作一起挡在采集门外，
 * 整词"侦探成旭"则连它自己退的那两部也不放。改法在 VideoNormalizer：母名收回成 ^锚死整名$、
 * 整词删除；本体《闯关东》(2008)/《大染坊》(2003) 照旧拒收，同批的《东北往事之江湖儿女》等一个没动。
 * 表侧只动 3 部墓碑（两张侦探成旭 + 闯关东前传）从 PURGES 挪进 RESTORES，老设备与预置库一起回活；
 * 《大染坊续》从来没退过（预置库里一直是 120 线的活条目），《闯关东2》从未入库——
 * 放行对这两部是"黑名单不再挡"，进不进得来由采集/回填按老口径自己判。
 */
object RedLinePurgeMigration {

    private const val TAG = "RedLinePurge"
    private const val PREFS = "library_purge"
    private const val KEY_DONE = "purged_version"

    /** 口径变了就 +1，让已经跑过的设备再来一轮（重跑幂等：退的已退、回的已回、改过号的第二次不再改） */
    private const val VERSION = 19

    internal data class Entry(val title: String, val year: String)

    /** 维持清退：简介里也挑不出红色信号（括号是豆瓣类型标签） */
    internal val PURGES: List<Entry> = listOf(
        Entry("烽火佳人", "2013"),                 // 爱情——清末民初贵族女性婚恋，只有一个"革命"孤词
        Entry("民国奇探", "2020"),                 // 喜剧 / 悬疑——民国探案
        Entry("警察遇到兵", "2010"),               // 喜剧 / 犯罪 / 悬疑 / 惊悚
        Entry("围屋里的桃花", "2008"),             // 爱情——围屋家族情感，红军只是背景一句
        Entry("专列一号", "2011"),                 // 悬疑——1949 专家专列护卫
        Entry("黎明追剿", "2011"),                 // 爱情——解放前潜伏线，主线是情仇
        /* 原表里还有《侦探成旭之千年迷局》《侦探成旭之龙城岁月》——2026-10-11 用户逐个放行，
         * 已挪进 RESTORES。它们本不是 v1 那批"标签全灰"的主角，是被黑名单裸词"侦探成旭"连坐的 */

        /* v3：预置库简介全量审。这 3 部的分类是豆瓣类型标签兜底猜出来的，通读简介没有一场仗、没有一个敌方实体 */
        Entry("风起洛阳", "2021"),                 // 悬疑——盛唐神都悬案，"春秋道"是内部谋反组织
        Entry("风起陇西", "2022"),                 // 谍战——三国魏蜀情报战，无抗日战争背景
        Entry("狂飙", "2023"),                     // 犯罪——当代扫黑，与革命战争年代无关

        /* v4：库内"暂无简介/一句话简介"的边缘条目，拿豆瓣全量简介逐条读后判掉的。
         * 它们的分类值都在七个红色类内（按分类一刀命中 0 条），越界在内容不在字段 */
        Entry("来不及说我爱你", "2024"),            // 爱情——匪我思存言情，军阀少帅×富家女，通篇无日军无党
        Entry("烟雨斜阳", "2010"),                  // 剧情——上海滩家产恩仇，1400 字简介零敌人词零革命词
        Entry("伪装者浓雾之下", "2026"),            // 片单外+源站无简介+单集形态，挑不出任何红色证据

        /* v5：活条目全量简介证据筛。这 18 条豆瓣简介通读完，主线全是言情/家族恩怨/商战/宅斗/探案/当代涉案/土匪
         * （《闯关东前传》原在这批里，2026-10-11 用户放行连坐的 5 部时挪进了 RESTORES） */
        Entry("第四片甲骨", "2011"),                // 悬疑——殷商文化+易学，首部甲骨题材文化悬疑剧
        Entry("东北往事之江湖儿女", "2012"),        // 剧情——三四十年代"一个男土匪和三个女土匪"
        Entry("情缘遗恨", "1999"),                  // 剧情——军阀混战乱三家三兄弟道不同，家族情仇
        Entry("大染坊", "2003"),                    // 剧情——清末到民国民族染织业商战，实业救国不是革命
        Entry("闯关东", "2008"),                    // 剧情——光绪年间山东人关东垦荒谋生，家族史
        Entry("来不及说我爱你", "2010"),            // 爱情——同一部匪我思存言情的另一条入库行（2024 版已先退）
        Entry("铁梨花", "2010"),                    // 剧情——二十年代晋陕女子嫁入赵家，宅斗寻宝传奇
        Entry("血色残阳", "2005"),                  // 悬疑——民国江南陶家大院夺家产
        Entry("剧场", "2014"),                      // 爱情——八十年代剧团台柱与记者的年龄差恋情
        Entry("海上孟府", "2013"),                  // 剧情——上海滩第一代民族工业者+帮派恩怨
        Entry("猎狐", "2020"),                      // 犯罪——当代经侦海外追逃，与革命战争年代无关
        Entry("我的二哥二嫂", "2015"),              // 剧情——70年代末恢复高考起的家庭情感编年史
        Entry("新神探联盟", "2013"),                // 悬疑——民国德城探案，蓝信人死亡预告
        Entry("女人花", "2007"),                    // 剧情——民国大学士三姐妹家难流散
        Entry("重返上海滩", "2003"),                // 动作——上海滩帮派火并、苦肉连环计
        Entry("百花深处", "2002"),                  // 剧情——北京胡同平民往事
        Entry("女人的战争", "2008"),                // 剧情——老上海靡靡之音里两个女子的爱恨杀机
        Entry("英雄祭", "2014"),                    // 动作——1928 黄浦江大亨义女复仇

        /* v6：②③桶人工确认。用户逐条点名退的 24 部——凡是"当代军队无战事""近代反侵略/旧民主主义"
         * 和"抗战题材被拍成偶像翻拍/情感戏"的都不再算红色；留下的只有敌方实体与战斗主线都在的那几条 */
        Entry("雪豹坚强岁月", "2014"),              // 《雪豹》翻拍版，用户判翻拍不算
        Entry("英雄联盟", "2013"),                  // 五位热血青年与敌军搏击（偶像化抗战）
        Entry("黎明前的抉择", "2013"),              // 战火失散+孪生姐妹顶替，主线是我党使命
        Entry("面具侠", "2014"),                    // 华策"面向年轻观众的轻型化作品"
        Entry("敌特在行动", "2009"),                // 1951 西南反特
        Entry("生死连", "2015"),                    // 剃头匠成英雄的战场军人戏
        Entry("如此多娇", "2004"),                  // 1953 军管会主任，建设年代干部戏
        Entry("铁血兄弟", "2013"),                  // 1907-1927 新青年探路，建党前后
        Entry("金水桥边", "2016"),                  // 1949 战斗英雄转业当警察，派出所日常
        Entry("铁甲舰上的男人们", "2015"),          // 甲午海战水兵
        Entry("兵峰", "2010"),                      // 当代西南边境武装控边
        Entry("战雷", "2013"),                      // 当代工兵修械班
        Entry("士兵突击", "2006"),                  // 当代钢七连
        Entry("无懈可击", "2007"),                  // 当代军演遭黑客
        Entry("绝密543", "2017"),                   // 五十年代末地空导弹部队
        Entry("王牌部队", "2021"),                  // 四十年跨度部队成长编年
        Entry("热血青春", "2015"),                  // 七十年代部队大熔炉
        Entry("狙击生死线", "2008"),                // 当代狙击手训练队
        Entry("天生要完美", "2015"),                // 90 后学员与 80 后教官
        Entry("灵与肉", "2018"),                    // 右派农场劳动改造，伤痕题材
        Entry("末代皇帝传奇", "2014"),              // 溥仪从皇帝到战犯
        Entry("护国军魂传奇", "2011"),              // 蔡锷反袁护国
        Entry("龙之战", "2017"),                    // 1885 镇南关抗法
        Entry("故梦", "2009"),                     // 清朝贵族少爷变平民

        /* v7：采后复查——同名异物闸门漏下的科幻短剧 */
        Entry("替身", "2026"),                     // 近未来 AI 家庭代管系统，撞了片单里 1943 哈尔滨谍战剧的名

        /* v8：设备自采九条新增逐条读简介——这两部在片单内但红色底线不过，用户裁决清退。
         * 与 09-24 那批同名异物墓碑不冲突：这里退的是"另一个年份的真片"，靠年份精确认领 */
        Entry("川岛芳子", "1989"),                 // 汉奸本人的传记片，无革命主线；且是 98 分钟电影形态
        Entry("黎明", "2012"),                     // 30 年代上海滩兄弟情变，通篇零敌人实体

        /* v9：源站赛事录像。标题里"南昌满天星足球队"撞上革命历史的"南昌"关键词，简介是"暂无简介"，
         * 逐日变化的赛事名进标题黑名单没意义，拦后续靠 SPORT_TITLE 的赛事词（只作用在标题上） */
        Entry("10月2日25-26赛季贵州村超国际足球赛第2轮南昌满天星足球队VS柬埔寨四季花明星足球队", "2026"),
        Entry("10月1日25-26赛季贵州村超国际足球赛山东科技大学中邦国际足球队VS南昌满天星足球队", "2026"),
        Entry("9月30日25-26赛季贵州村超国际足球赛南昌满天星足球队VS贵阳红润·林城足球队", "2026"),

        /* v10：源站古装短剧。"大将军"里的"大将"撞上革命历史关键词，简介为空，两道闸门都没拦住。
         * 分类器已把"大将"收紧成"大将(?!军)"、NEGATIVE_TITLE 加"和离"，这里只清已经爬上来的 */
        Entry("携女和离，我转身嫁给大将军", "2026"),

        /* v11：预置库存量。v6 人工裁决口径下"近代反侵略/旧民主主义"整桶退库，这部当时漏在表外——
         * 它的分类靠"革命历史"关键词进的，简介里没有一个敌人实体词。拒采依据已进标题黑名单 */
        Entry("护国大将军", "2011"),

        /* v13：用户点名。靠"以抗日战争后期为历史背景"这句话过的简介兜底，主线却是三位风尘女子的爱情 */
        Entry("乱世三美人", "1988"),

        /* v15：不是越界，是无源可播——百度源把它 128 集全压成 JPEG 幻灯片，跨站补线五道闸门跑完仍无解，
         * 用户裁决清退。剧名不进黑名单（同名 2011 版是活条目，连坐不得），拦后续靠墓碑 */
        Entry("中国远征军", "2005"),

        /* v16：用户逐条看过详情页原话判死的三部源站网文短剧（都在设备上，预置片库没有这三行）。
         * 拒采依据是体裁词，不进标题黑名单，理由同 v10：同族标题换一套说辞就会重新上架 */
        Entry("摄政王的逗比特工王妃不好惹", "2026"),     // 标题"特工"命中谍战；古风言情短剧
        Entry("我从闺秀做到禁军统领", "2026"),           // 由体裁词"禁军统领"拒采；网文升级流短剧
        Entry("物理超度修仙界", "2026"),                // 简介"地球远征军"命中抗战兜底；星际机甲修仙短剧

        /* v17：用户原话"重复的删"。三条都不是另一部剧，是同一部剧被源站换了假年份又收一遍，
         * 库里已有年份正确、带完整简介的那条（2012/2015/2017），留的是那条、退的是这三条。
         * 剧名一律不进黑名单——它会连坐同名那条正确的活条目；拦后续靠墓碑（同名同年命中即永久拒收），
         * 源站再换一个假年还能再进来一次，那是三项两同判重在"一方简介为空"时的口径洞，另案 */
        Entry("一触即发", "2024"),                   // 火狐"暂无简介"+打包线(第21-40/41-70集)，同部=2012 钟汉良谍战
        Entry("绝路逢生", "2025"),                   // 同上，打包线到"第61-83集完结"，同部=2015 李京《绝路逃生》
        Entry("惊蛰", "2024")                        // 打包线"第61-80集"，同部=2017 马鲁剑谍战
    )

    /** v1 误退、按总表简介证据捞回：敌人实体词与战争年代主线都在。v19 又进 3 部——用户放行的连坐条目 */
    internal val RESTORES: List<Entry> = listOf(
        Entry("追杀横路靖六", "2008"),             // 1944 冀中、日军、鬼子、伪军、八路军、沦陷
        Entry("二号交通站", "2011"),               // 1943 敌后战场、抗日根据地、八路军
        Entry("铁血玫瑰", "2013"),                 // 抗战上海孤岛、日军、特高课、中共地下党
        Entry("密战峨眉", "2012"),                 // 抗战时期日军夺国宝
        Entry("青盲", "2012"),                     // 八年抗战后国共内战，情报/特务/潜伏
        Entry("破局1950", "2020"),                 // 抗美援朝、国民党特务"春雷计划"
        Entry("尖刀队", "2012"),                   // 解放战争华东野战军特别行动队
        Entry("铜鼓密码", "2019"),                  // 日本间谍、抗日、护宝

        /* v19：2026-10-11 用户对"被裸母名连坐的 5 部"逐个放行，其中这 3 部是墓碑，随迁移回活。
         * 放行是内容裁决（5 部全在豆瓣片单里），不是口径松动——本体《闯关东》(2008)/《大染坊》(2003)
         * 照旧拒收，《东北往事之江湖儿女》等同批条目一个没动 */
        Entry("侦探成旭之千年迷局", "2008"),        // 原 v1 判退，实为被黑名单裸词"侦探成旭"连坐
        Entry("侦探成旭之龙城岁月", "2008"),        // 同上
        Entry("闯关东前传", "2013")                 // 原 v5 判退，实为被裸母名"闯关东"连坐
    )

    internal data class Stats(
        val purged: Int,
        val restored: Int,
        val linesDropped: Int,
        val linesRestored: Int,
        val statusNormalized: Int = 0,
        val orphanLinesTombstoned: Int = 0,
        /** 下面两项是 purged 的拆分，只为日志对得上账：清单之外的两轮按模式扫出来的存量 */
        val sportPurged: Int = 0,
        val trailerPurged: Int = 0,
        val singleEpisodePurged: Int = 0,
        /** 打包线路改号：一行装 20 集的那种块，episode_index 从行下标改成范围右端，单位是行 */
        val packedLinesRenumbered: Int = 0,
        /** 空简介按豆瓣总表回填的条数（用户裁夺，不退库） */
        val synopsesBackfilled: Int = 0,
        val progressPruned: Int = 0,
    )

    /** 空简介判定的 SQL 粗筛上限：真简介远长于此，短到这里才值得回 Kotlin 逐条判占位文案 */
    private const val SHORT_SYNOPSIS_MAX_LEN = 30

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val stats = runCatching {
            withContext(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(context)
                /* 简介回填的参考文本在事务外读：apply 里只有 db，拿不到 Context。
                 * 读一次就够——候选行只有个位数，表却有一千多部，别在事务里逐条查 */
                val candidates = db.videoDao().getShortSynopsisRows(SHORT_SYNOPSIS_MAX_LEN)
                val refs = SynopsisGate.rawSynopses(context, candidates.map { it.title })
                apply(db, refs)
            }
        }.onFailure { Log.e(TAG, "红线清退迁移失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(
            TAG,
            "红线清退迁移完成(v$VERSION)：本轮回退 ${stats.restored} 部（线路 +${stats.linesRestored}），" +
                "本轮清退 ${stats.purged} 部（线路 -${stats.linesDropped}）；" +
                "墓碑口径归一 status ${stats.statusNormalized} 行、孤儿线路 ${stats.orphanLinesTombstoned} 条；" +
                "清单之外按模式扫出 赛事 ${stats.sportPurged} 条、预告物料 ${stats.trailerPurged} 条、" +
                "单集形态 ${stats.singleEpisodePurged} 部；" +
                "打包线路集数改号 ${stats.packedLinesRenumbered} 行、空简介按总表回填 ${stats.synopsesBackfilled} 部；" +
                "清退条目名下的观看痕迹删 ${stats.progressPruned} 条；" +
                "表内共 ${PURGES.size} 退 / ${RESTORES.size} 回，已在库外的不重复计"
        )
    }

    /**
     * 抹掉记号，让下一次开机在这份库上重跑一遍（从 U 盘恢复片库时用）。
     *
     * 这条是五条开机迁移里唯一会改片库规模的：外来那份库可能是老版本打的包，
     * 没跑过 v$VERSION 的清退，换完不重跑就等于把越界片子直接摆上首页。
     */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_DONE).apply()
    }

    /** 先回后退：回滚要按墓碑行身上的时间戳认领线路，晚一步会被本轮软删覆盖掉口径 */
    internal suspend fun apply(
        db: AppDatabase,
        synopsisRefs: Map<String, String> = emptyMap()
    ): Stats {
        var purged = 0
        var restored = 0
        var linesDropped = 0
        var linesRestored = 0
        var statusNormalized = 0
        var orphanLines = 0
        var sportPurged = 0
        var trailerPurged = 0
        var singleEpisodePurged = 0
        var renumbered = 0
        var backfilled = 0
        var progressPruned = 0
        db.withTransaction {
            val now = System.currentTimeMillis()
            for (entry in RESTORES) {
                for (tomb in db.videoDao().getTombstonesByTitleYear(entry.title, entry.year)) {
                    linesRestored += db.playLineDao().restoreLinesPurgedAt(tomb.id, tomb.purgedAt, now)
                    restored += db.videoDao().restoreFromTombstone(tomb.id, now)
                }
            }
            for (entry in PURGES) {
                for (id in db.videoDao().getActiveIdsByTitleYear(entry.title, entry.year)) {
                    linesDropped += db.playLineDao().softDeleteAllForVideo(id, now)
                    purged += db.videoDao().markTombstone(id, now)
                }
            }
            /* 赛事存量：标题逐日变化，认不了"标题+年份"，只能拿闸门那份词表扫一遍活条目标题。
             * 放在清单之后扫，同一批里刚被清单退掉的不会再被计第二次（查询只取 deleted=0） */
            for (row in db.videoDao().getActiveTitleRows()) {
                if (!VideoNormalizer.isSportsTitle(row.title)) continue
                linesDropped += db.playLineDao().softDeleteAllForVideo(row.id, now)
                purged += db.videoDao().markTombstone(row.id, now)
                sportPurged++
            }
            /* 预告物料存量：用户原话"影视名称带有 预告片 的全部过滤掉"。预置库按标题 LIKE 查是 0 条，
             * 但设备自采不受预置库约束，只能像赛事那样按词表扫标题；词表与闸门共用一份，不在 SQL 里抄第二遍 */
            for (row in db.videoDao().getActiveTitleRows()) {
                if (!VideoNormalizer.isTrailerTitle(row.title)) continue
                linesDropped += db.playLineDao().softDeleteAllForVideo(row.id, now)
                purged += db.videoDao().markTombstone(row.id, now)
                trailerPurged++
            }
            /* 集数口径修复（用户原话"一行20集导致集数口径失真 这个要想办法解决"）：
             * 火狐系那种整块打包线（每行写成"第21-40集"）过去按行下标编号，而片库里的"集数"
             * 到处读的都是 MAX(episode_index)——徽章、末集判完、单集闸门、采后复查全跟着失真。
             * 这里把整块都是范围名的线路改成按范围右端编号，一处改号，所有读数一起对齐。
             * **必须排在单集形态清扫之前**：一块只有一行的打包线在旧口径下"只有一集"，
             * 会被下面那条清扫当成单集退掉——那才是真的把 80 集的剧杀了。 */
            for (block in db.playLineDao().getRangeNamedBlocks()) {
                val rows = db.playLineDao().getActiveBlockRows(block.videoId, block.sourceSiteId, block.lineName)
                val names = rows.map { it.episodeName }
                if (!EpisodeNaming.isPackedBlock(names)) continue
                rows.forEachIndexed { index, row ->
                    renumbered += db.playLineDao().renumberLine(row.id, EpisodeNaming.episodeIndexOf(names, index))
                }
            }
            /* 空简介回填（用户裁夺"按总表回填这 20 条空简介"）：源站没货不等于片子有问题，
             * 豆瓣总表里有同名条目的就把原文简介补回来。判据用闸门那份，SQL 只做长度粗筛；
             * 真给了一句话简介的行（哪怕短到 13 字）不在这一步动——那是源站能拿到的全部 */
            for (row in db.videoDao().getShortSynopsisRows(SHORT_SYNOPSIS_MAX_LEN)) {
                if (!SynopsisGate.rejectsBlankSynopsis(row.description)) continue
                val text = synopsisRefs[SynopsisGate.normalize(row.title)] ?: continue
                backfilled += db.videoDao().backfillSynopsis(row.id, text, row.description ?: "")
            }
            /* 单集形态存量：用户口径"我要的是电视剧"。豁免线与采集闸门共用同一个常量，
             * 免得将来调这一年时只改了一处 */
            for (id in db.videoDao().getActiveSingleEpisodeIds(SINGLE_EPISODE_EXEMPT_YEAR)) {
                linesDropped += db.playLineDao().softDeleteAllForVideo(id, now)
                purged += db.videoDao().markTombstone(id, now)
                singleEpisodePurged++
            }
            // 归一放最后：本轮被退回的条目此时已是活条目，它名下那些曾挂在墓碑上的线路本就该跟着活
            statusNormalized = db.videoDao().normalizeTombstoneStatus()
            orphanLines = db.playLineDao().tombstoneOrphanLines()
            /* 痕迹跟着片子走：删的只认墓碑，所以放在全部清退之后跑一次，既收本轮，
             * 也收 v1~v13 遗留在设备上的幽灵进度行 */
            progressPruned = db.progressDao().deleteProgressOfPurged()
        }
        return Stats(
            purged, restored, linesDropped, linesRestored, statusNormalized, orphanLines,
            sportPurged, trailerPurged, singleEpisodePurged, renumbered, backfilled, progressPruned
        )
    }
}
