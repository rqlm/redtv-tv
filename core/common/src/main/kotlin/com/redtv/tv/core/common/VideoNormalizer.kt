package com.redtv.tv.core.common

import com.github.houbb.opencc4j.util.ZhConverterUtil

/**
 * 剧名归一化（繁→简、去符号）、去重指纹、红色主题关键词分类
 */
object VideoNormalizer {

    private val YEAR_OK = Regex("\\d{4}")

    /** 简介参与判重时归一化后的最短长度：一句话简介不足以证明是同一部 */
    private const val DESC_MIN_LEN = 20

    /** 复查页的题名长度警报线：见 isLongTitle */
    private const val LONG_TITLE_CHARS = 12

    /**
     * 分类关键词，按优先级匹配。
     *
     * `internal` 是给 `:tools:trainer` 分层的：MOD-1 教材的层② 判据只认"军旅/年代"两张表，
     * 走 [classify] 会被黑名单和"谍战"抢判，把内容非红的片子错算成"红而用户不收"。
     */
    // L4 阶段 A：拆出 :core:common 后 app 侧测试跨模块读这些词表钉口径，internal 不再够用
    val CATEGORY_PATTERNS = linkedMapOf(
        "抗战" to Regex("抗日|抗战|地道|地雷|亮剑|淞沪|太行|血战|敌后|武工队|铁道游击|野火春风|鬼子|战火|雪豹|苍狼|电波" +
                "|平原游击|平原烽火|新四军|八路军|抗联|杨靖宇|赵一曼|狼牙山|小兵张嘎|三毛从军|鸡毛信|双枪老太婆|江姐|白毛女|洪湖赤卫|红色娘子军" +
                "|南征北战|那年来了鬼子|二炮手|太行之脊|绝命后卫|东北抗日|铁道卫士|英雄虎胆" +
                /* 敌人实体与战役专名：只可能出现在抗日戏里，用作标题级硬判据 */
                "|远征军|卢沟桥|七七事变|九一八|台儿庄|百团大战|特高课|宪兵队|皇军|皇协军|汪伪|伪满"),
        "谍战" to Regex("谍|潜伏|风筝|伪装者|黎明之前|军统|地下党|特工|红色电波" +
                "|叛逆者|秋蝉|红蔷薇|孤舟|薄冰|梅花档案|猎鹰1949|飞虎神鹰|大漠枪神|五号特工组|誓言无声|无悔追踪|地下地上|密战|胜算|风语|追风者"),
        "解放战争" to Regex("解放战争|渡江|大决战|淮海|挺进|西柏坡|石家庄|中原|解放大西南|解放海南|打过长江|红日|大转折|大进军"),
        "抗美援朝" to Regex("抗美援朝|上甘岭|金刚川|志愿军|长津湖|奇袭白虎团|三八线|冰雕连|松骨峰|英雄儿女|鸭绿江|血战松骨峰"),
        /* "南昌"裸词收紧成"南昌起义"：源站把"贵州村超国际足球赛 南昌满天星足球队VS……"当 vod 发，
         * 一座城市名就把比赛录像送进了革命历史。库内 8 条简介带"南昌"的（井冈山/叶挺将军/星火云雾街…）
         * 都不靠这个关键词进门，收紧后一部不少；真有《南昌起义》入站仍然命中 */
        "革命历史" to Regex("长征|延安|建国|觉醒年代|革命|恰同学|湘江|古田|八一|南昌起义|辛亥" +
                /* "大将"排除"大将军"：源站把《携女和离，我转身嫁给大将军》这类古装短剧当 vod 发，
                 * 靠"大将军"里的"大将"混进了革命历史；《粟裕大将》《大将许光达》不受影响 */
                "|毛泽东|邓小平|周恩来|朱德|彭德怀|刘伯承|贺龙|陈毅|粟裕|聂荣臻|徐向前|罗荣桓|陈赓|大将(?!军)|元帅" +
                "|井冈山|秋收起义|建党|建军|换了人间|开天辟地|掩不住的阳光|可爱的中国|共产党人|海棠依旧|外交风云|法兰西岁月" +
                "|问苍茫|西北岁月|天下同心|破晓东方|大道薪火|鲲鹏击浪|浴血荣光|队伍向太阳|光荣与梦想|闪闪的红星|红星照耀"),
        "军旅" to Regex("士兵突击|特战|军魂|王牌部队|顺溜|团长我的团|生死线|火蓝刀锋|鹰隼|垂直打击|蓝军|战旗|战雷|弹孔|号手就位|绝密543|空降兵"),
        "年代" to Regex("沂蒙|山海情|功勋|红高粱|横空出世|五星红旗|焦裕禄|孔繁森|谷文昌|雷锋|邓稼先|钱学森|于敏|右玉" +
                "|高山下的花环|董存瑞|黄继光|邱少云|冰山上的来客|野火春风斗古城")
    )

    /**
     * 二级判定：标题不含关键词的红色剧，靠简介里的强信号词识别。
     * 只放专有名词——"潜伏"这类日常动词曾让 我不是大师/法医秦明/假面良人 三部无关剧凭简介混进来。
     */
    private val DESC_PATTERNS = linkedMapOf(
        "抗战" to Regex("抗日|侵华|日军|日寇|鬼子|新四军|八路军|抗联|伪军|敌占区|大扫荡|南京大屠杀|汪伪|游击队" +
                "|皇军|皇协军|特高课|宪兵队|卢沟桥|七七事变|九一八|台儿庄|百团大战|细菌战|慰安妇|731|太平洋战争|远征军|珍珠港|清乡|沦陷区|伪满"),
        "谍战" to Regex("军统|中统|地下党|特科|情报站|白色恐怖|特务电台"),
        "解放战争" to Regex("解放战争|渡江战役|淮海战役|辽沈战役|剿匪|国民党军"),
        "抗美援朝" to Regex("抗美援朝|志愿军|上甘岭|板门店|美军陆战"),
        "革命历史" to Regex("红军|苏区|根据地|遵义会议|井冈山|建党|一大代表|共产党|毛主席")
    )

    /** 三级判定：来源分类名即战争题材 */
    private val TYPE_WAR = Regex("战争")

    /** 命中即判非红色：言情/家庭类题材排除词。"近未来"是科幻短剧的体裁自陈，
     *  库内 930 条活条目简介零命中，专治撞了红色剧名字的科幻片（《替身》2026）。
     *  "和离"是 v10 补的古装短剧体裁词：同族标题还会换成"嫁给太子""嫁给王爷"，光堵"大将"堵不完。
     *  v16 三个词是用户逐条点名"一看就知道不是我要的"那批网文短剧的体裁自陈，
     *  四个候选词里"闺秀"（豆瓣总表《边城》《天涯咫尺》简介在用）和"禁军"（《川西大决战》简介在用）
     *  会连坐真红色剧，所以一部都没收进这张表；留下的三个在 1087 行库（含墓碑）标题+简介、
     *  豆瓣双片单 1503 行、简介总表 1140 行上全部零命中。
     *  "修仙"同时补住简介兜底的一个洞：《物理超度修仙界》的简介里有"远征军"，
     *  那个词在库内是 12 条真抗战剧的正当证据，不能收紧，拦它只能靠体裁词
     *  v21 三个词（穿书/末世/囤货）是用户 2026-10-19 点名清退《穿书末世我靠系统囤货逆袭第四季》
     *  时收的：那条是自动采集爬上来的网文短剧，靠来源自报"抗战"过了分类器，所以不能只靠墓碑——
     *  同族标题换一套说辞就会再进来一次。三个词在 872 条活条目标题+简介、豆瓣双片单 1501 行、
     *  简介总表 1140 行五个维度全部零命中。另外核过两个候选：
     *  "系统"在 5 条活条目简介（古城谍影/特殊使命/决杀/誓言/谍战之特殊较量）和
     *  2 条总表简介（谍战之特殊较量/无懈可击）里是真文案，收了就连坐，跟"闺秀""禁军"同判；
     *  "逆袭"虽然五个维度今天零命中，但它是普通叙事动词、不是体裁自陈，不值这个风险。
     *  internal 只给 RedLineWordCollateralTest 逐词核连坐用，不是给业务代码开的口子 */
    val NEGATIVE_TITLE = Regex("爱情|恋爱|暗恋|告白|相亲|婚|偶像|甜|总裁|都市|近未来|和离" +
            "|王妃|禁军统领|修仙|穿书|末世|囤货")

    /**
     * 赛事录像排除词：只作用于**标题**，绝不进简介判定。
     * 43 个候选词扫全库 1087 行（含墓碑）标题零命中、扫豆瓣双片单 1503 行标题零命中，
     * 但简介侧有 6 条活剧踩中（《战火西北狼》"反攻中超限"、《军统枪口下的女人》"全运动"、
     * 《间谍家族》《小楼又东风》"对阵"、《好家伙》"对垒"、《穿越火线》"电竞"）——
     * 这些词一旦下进简介判定就把真红色剧拒之门外了，所以单独成一个只在标题层生效的闸门。
     * internal 同上，只给连坐核查测试读 */
    val SPORT_TITLE = Regex(
        "vs|对阵|对垒|第\\d+轮|联赛|杯赛|锦标赛|运动会|邀请赛|公开赛|大师赛|挑战赛|大奖赛" +
            "|世界杯|亚运|奥运|全运|中超|英超|西甲|意甲|德甲|欧冠|村超|村ba|赛季" +
            "|足球|篮球|排球|乒乓球|羽毛球|台球|棒球|冰球|高尔夫|马拉松|电竞" +
            "|集锦|全场回放|直播回放|友谊赛|热身赛|预选赛"
    )

    /**
     * 预告物料排除词：用户原话"影视名称带有 预告片 的全部过滤掉，不要"。
     * 和赛事闸门同理，**只作用于标题**，不并进 TITLE_BLACKLIST：黑名单连简介一起查，
     * 而"预告片"是发行物料名，完全可能出现在别的剧的简介或物料说明里，进了黑名单就成连坐。
     * 连坐核查（口径同上，见 RedLineWordCollateralTest）：库 1087 行标题与简介、
     * 豆瓣双片单 1501 行、简介总表 1140 行**全部零命中**，所以整词收进来不会挡掉任何一部在库剧
     */
    val TRAILER_TITLE = Regex("预告片")

    /** 人工判定非红色（商业片/港娱/网文短剧/境外战争片），永久拒绝入库。
     *  internal 是给 RedLinePurgeMigrationTest 核锚定项用的，不是给业务代码开的口子 */
    val TITLE_BLACKLIST = Regex(
        "血战东印度|特工老爸|特工别闹|中原镖局|特工穿荒年|蛰伏十年|厨神特工|特工科恩|斯大林格勒|纳尔维克" +
                /* 裸词"血战到底"实测在预置库 1087 行与豆瓣双片单里都没有它点名的那部同名片，
                 * 却把《川军团血战到底》（双片单在列、8.3 分抗战剧、19 站重扫 14 家有货且年份对齐）
                 * 连坐判死；锚死后简介侧"与日本侵略者血战到底"这类正常文案也不再误伤
                 * （遍地英雄/河山）——依据见 RedLineWordCollateralTest */
                "|革命往事|悬崖上的野餐|特工女王|你的王妃|冒牌特工|东厂喋血|^血战到底$|血战丛林|血战王朝|迷你特工" +
                "|巾帼枭雄之悬崖|c9特工|栋笃特工|特工蹦擦擦|神捕|喋血金兰|喋血北关|木兰" +
                "|开往悬崖的火车|不死特工|小鬼特工|浴火特工|鬼子来了" +
                /* H4 全量重采审查清退 */
                "|沙漠白日|瑠公圳|狄仁杰|战地九飞龙|华沙之战|无知的声音|利迪策|动物奇缘|^桥$|桥1969|瓦尔特|逆缘|听海涌" +
                "|寒冷的1918|橡树十万火急|苏菲的供词|昨夜将至|灯落惊尘|荣耀的阶梯|同门兄弟|天大地大|昙花梦" +
                "|燃烧岁月|生化巨兽|九反威龙|使徒行者|^a计划|东方之珠|蜀山奇侠|降魔的|张保仔|卧底娇娃|卧底神探" +
                "|卫国先锋|西玛之歌|精忠报国|解放[2-5]|苏芬|一九四四|亚塞诺瓦茨|亚洲风暴|羞耻1968|红军与白军" +
                "|无望的人们|上升1977|围困[2-4]|一代人|普通一兵|何日君再来|木府风云|布衣小子|我在民间破诡事" +
                "|白夜破晓|危情逆恋|燃双为昼|改头换面|枕红妆|大明暗影|长安二十四计|往事云烟|一代枭雄|太平轮" +
                "|亲陌公园|野茱萸|野人之|星星月亮太阳|心曲|1941年夏天|血誓|亡命天涯|点解|难兄难弟|至死不渝" +
                "|雾锁南洋|白蛇后传|信约|东北狠人|义剑奇侠|最后一张王牌|蛙女|千面先生|少年歌行|enemy|冰雨火" +
                "|传家2022|大国船梦|兴安岭老猎人|佛坪|火车司机的儿子" +
                /* 同源异名重复 */
                "|校歌2025|生还2025|苦菜花2026|傻儿师长2026|人民的选择2026|英雄连2020|浴血忠魂2026|烽烟未尽" +
                "|黑风行动|闪闪的红星1974|奇袭1960|上海大风暴粤语|上海大风暴粤语版|上海大风暴普通话版" +
                /* v4 边缘条目简介全审：前两条豆瓣简介通篇言情/家族恩仇，一个敌人实体都没有；
                 * 第三条是片单外、源站无简介的单集网大，标题蹭"伪装者"进来 */
                "|来不及说我爱你|烟雨斜阳|伪装者浓雾之下" +
                /* v5 活条目全量简介审：豆瓣简介通篇家族/商战/宅斗/探案/言情/当代涉案，零敌人零革命词。
                 * 短名一律加锚，避免"剧场/猎狐/女人花"误伤合法剧名。
                 * "大染坊""闯关东"曾是裸母名，故意盖住同族续作；2026-10-11 用户逐个放行那 5 部
                 * （全在豆瓣片单里），母名收回成锚死整名——只留本体，续作/前传出表 */
                "|第四片甲骨|东北往事之江湖儿女|情缘遗恨|^大染坊$|^闯关东$|铁梨花|血色残阳|海上孟府" +
                "|我的二哥二嫂|新神探联盟|重返上海滩|百花深处|女人的战争|英雄祭|^剧场$|^猎狐$|^女人花$" +
                /* v6 人工裁决：当代军旅（戏里没战事）、近代反侵略/旧民主主义、偶像翻拍与情感化的抗战题材。
                 * 《雪豹》本尊不在表内，所以只点"雪豹坚强岁月"这个翻拍名，不能拿"雪豹"当排除词；
                 * 成语类的四个短名（热血青春/无懈可击/故梦/灵与肉）必须锚死整名——黑名单也查简介，
                 * 不锚就会让别的红色剧因为简介里出现"防守无懈可击""热血青春"而被误拒 */
                "|雪豹坚强岁月|英雄联盟|黎明前的抉择|面具侠|敌特在行动|生死连|如此多娇|铁血兄弟|金水桥边" +
                "|铁甲舰上的男人们|士兵突击|绝密543|王牌部队|狙击生死线|天生要完美|末代皇帝传奇|护国军魂传奇|龙之战" +
                "|^兵峰$|^战雷$|^热血青春$|^无懈可击$|^故梦$|^灵与肉$" +
                /* 守卫测试补漏：这些剧只退了库、没进黑名单。墓碑按"标题+年份"拦，
                 * 源站换个年份回带同一部就会作为新行复活（川岛芳子/螳螂/猎人 已经实测发生过）。
                 * 九个词在 930 条活条目的标题和简介里全部零命中，所以一律不锚；
                 * 只有"狂飙"是两字常用词（"民族狂飙"这类会出现在别的剧简介里），必须锚死整名。
                 * "侦探成旭"整词于 2026-10-11 用户放行时删除：它不是"本体+同族"，两个名字本身就是它退的
                 * 那两部，留着裸词只会连带判死它俩自己 */
                "|烽火佳人|民国奇探|警察遇到兵|专列一号|围屋里的桃花|黎明追剿|风起洛阳|风起陇西|^狂飙$" +
                /* v8 设备自采复查清退的两部。两个都必须锚死整名：黑名单连简介一起查，
                 * "黎明"不锚会连坐 22 条活条目（黎明之前/断刺/猎鹰1949/飞虎神鹰…），
                 * "川岛芳子"不锚会让简介里提到这个历史人物的《东方战场》《东方红1949》被误拒 */
                "|^川岛芳子$|^黎明$" +
                /* v11 人工裁决：《护国大将军》(2011) 简介通篇是辛亥革命—袁世凯攫权—二次革命，
                 * 与已退的《护国军魂传奇》同属"近代反侵略/旧民主主义"桶。不锚的依据：全库 1096 行
                 * （含墓碑）标题和简介里除它自己以外零命中，不存在连坐别的红色剧的可能 */
                "|护国大将军" +
                /* v13 用户点名：《乱世三美人》(1988) 简介自陈"以三位风尘女子的爱情故事为主线"，
                 * 抗日战争只是"地处大后方的山城"这层背景，与 v5 退掉的《烽火佳人》《黎明追剿》同型。
                 * 全库 1087 行（含墓碑）标题和简介除它自己以外零命中，不需要锚 */
                "|乱世三美人" +
                /* v17 防回采：208 条墓碑逐条过一遍 classify 之后的三道形态闸门，只有这 15 部
                 * 既不被单集闸拦（多集，或 2026 豁免的单集）、又没有同名活剧集顶着——源站换个年份
                 * 回带同一部就会作为新行复活。其余墓碑已由形态闸门兜住，不需要按名收紧；
                 * 通用"墓碑同名即拒"会把长征1996/地道战/地雷战/英雄虎胆这类只因电影形态被退的
                 * 经典红色片永久锁死，所以这里只逐条点名。
                 * 《中国远征军》不加：活标题 1（库里的 2011 版）/活简介 8/豆瓣片单 2/简介总表 7，
                 * 裸词与 ^锚$ 两种形态都会杀掉那条活条目 */
                "|^四渡$|^熔城$|^醒来2026$|^辛亥革命$|^八面埋伏" +
                "|有朋自远方来第[5五]季|特战英雄榜|马背上的银行|地道女英雄|聪明的顺溜之雄鹰小子" +
                "|从乱葬岗到幽冥之主|关索岭|古寨枪声|烟烽未尽"
    )

    /** 明确境外产地：公益红色主题只收国产/华语 */
    private val FOREIGN_AREA = Regex("美|英|日|韩|法|德|俄|泰|意大|西班|瑞典|挪|加拿大|澳|新西兰|欧|印度")

    /**
     * 繁体→简体，去空格与常见符号，小写化
     */
    fun normTitle(title: String): String {
        if (title.isBlank()) return ""
        var s = ZhConverterUtil.toSimple(title)
        s = s.replace(Regex("[\\s【】\\[\\]()（）《》·、,，.!！?？:：/\\\\\\-—~']"), "")
        return s.lowercase()
    }

    /**
     * 归一剧名 + 年份指纹；年份非法则置空串参与指纹
     */
    fun dedupKey(title: String, year: String): String {
        val y = if (YEAR_OK.matches(year.trim())) year.trim() else ""
        return "${normTitle(title)}|$y"
    }

    fun cleanYear(year: String): String? {
        val y = year.trim()
        return if (YEAR_OK.matches(y)) y else null
    }

    /** 判重用：归一化简介，过短（或缺失）一律当作"没有简介"，否则两部空简介会被算成相同 */
    fun normDesc(desc: String?): String? {
        val d = normTitle(desc ?: "")
        return if (d.length >= DESC_MIN_LEN) d else null
    }

    /**
     * 三项两同判重：剧名/年份/简介中任意两项相同即视为同一部。
     * 空值和过短简介不计入"相同"，否则两部同年且都没简介的剧会被误判成重复。
     */
    fun isSameVideo(
        titleA: String, yearA: String?, descA: String?,
        titleB: String, yearB: String?, descB: String?
    ): Boolean {
        var same = 0
        val na = normTitle(titleA)
        if (na.isNotEmpty() && na == normTitle(titleB)) same++
        val ya = cleanYear(yearA ?: "")
        if (ya != null && ya == cleanYear(yearB ?: "")) same++
        val da = normDesc(descA)
        if (da != null && da == normDesc(descB)) same++
        return same >= 2
    }

    /** 尾部年份后缀：只在与字段年份一致时才可能是"题名带年"而不是正名内嵌年份（兵变1929） */
    private val LOOSE_YEAR_SUFFIX = Regex("(19|20)\\d{2}$")

    /** 版本词后缀：与正名区分的是发行版本（网络版/未删减版），不是另一部剧 */
    private val LOOSE_VERSION_SUFFIX = Regex("(网络版|高清版|未删减版)$")

    /**
     * 剥后缀的归一剧名（判重放宽版的模糊比对面）：
     * 先剥与字段年份一致的尾部年份（长度守卫防"1984"剥成空），再剥版本词。
     * dedup_key 指纹仍用 [normTitle]，本函数只服务 [isSameVideoLoose] 与候选捞取。
     */
    fun looseTitle(title: String, year: String?): String {
        var s = normTitle(title)
        val y = cleanYear(year ?: "")
        if (y != null && s.length > 4) {
            val m = LOOSE_YEAR_SUFFIX.find(s)
            if (m != null && m.value == y) s = s.removeSuffix(m.value)
        }
        return LOOSE_VERSION_SUFFIX.replace(s, "")
    }

    /**
     * 判重放宽版（DEDUP-FIX）：在 [isSameVideo] 三项之外补两个受守卫的桶——
     * - 剥后缀题名相同：只在「年份也同」或「任一年份缺失」时计数
     *   （守卫：年份都非空且不同的版本对，不许被剥名连坐，如 铁道游击队 2005 vs 1985）；
     * - 地区+分类相同：只在任一年份缺失时计数（魔都类接口不带年份）。
     * 任两项成立即同一部，旧桶行为原样保留。
     */
    fun isSameVideoLoose(
        titleA: String, yearA: String?, areaA: String?, categoryA: String?, descA: String?,
        titleB: String, yearB: String?, areaB: String?, categoryB: String?, descB: String?
    ): Boolean {
        var same = 0
        val na = normTitle(titleA)
        if (na.isNotEmpty() && na == normTitle(titleB)) same++
        val ya = cleanYear(yearA ?: "")
        val yb = cleanYear(yearB ?: "")
        val yearSame = ya != null && ya == yb
        if (yearSame) same++
        val da = normDesc(descA)
        if (da != null && da == normDesc(descB)) same++
        val eitherYearMissing = ya == null || yb == null
        val la = looseTitle(titleA, yearA)
        if (la.isNotEmpty() && la == looseTitle(titleB, yearB) && (yearSame || eitherYearMissing)) same++
        if (eitherYearMissing && areaCompatible(areaA, areaB) && categoryEqual(categoryA, categoryB)) same++
        return same >= 2
    }

    /** 地区兼容：非空且任一包含另一个（"大陆" vs "中国大陆"） */
    private fun areaCompatible(a: String?, b: String?): Boolean {
        val x = (a ?: "").trim()
        val y = (b ?: "").trim()
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }

    /** 分类相等：非空且完全一致 */
    private fun categoryEqual(a: String?, b: String?): Boolean {
        val x = (a ?: "").trim()
        return x.isNotEmpty() && x == (b ?: "").trim()
    }

    /**
     * 依据剧名+来源分类判定红色主题类别，非红色返回 null
     */
    fun classify(title: String, typeName: String, area: String, desc: String? = null): String? {
        val norm = normTitle(title)
        if (TITLE_BLACKLIST.containsMatchIn(norm)) return null
        if (NEGATIVE_TITLE.containsMatchIn(norm)) return null
        if (SPORT_TITLE.containsMatchIn(norm)) return null
        if (TRAILER_TITLE.containsMatchIn(norm)) return null
        if (isForeignArea(area)) return null

        val text = norm + normTitle(typeName)
        for ((category, pattern) in CATEGORY_PATTERNS) {
            if (pattern.containsMatchIn(text)) return category
        }

        // 简介兜底先于"来源分类含战争"：源站的"战争"标签涵盖抗美援朝(三八线)、长征(绝命后卫师)、
        // 剿匪(迷雾重重)、解放战争(战火熔炉)，让它先返回就会把这四类的剧全部错归成"抗战"
        if (!desc.isNullOrBlank()) {
            val dn = normTitle(desc)
            if (!TITLE_BLACKLIST.containsMatchIn(dn) && !NEGATIVE_TITLE.containsMatchIn(dn)) {
                for ((category, pattern) in DESC_PATTERNS) {
                    if (pattern.containsMatchIn(dn)) return category
                }
            }
        }

        val typeNorm = normTitle(typeName)
        if (TYPE_WAR.containsMatchIn(typeNorm)) return "抗战"

        return null
    }

    fun isForeignArea(area: String): Boolean {
        val a = area.trim()
        return a.isNotEmpty() && FOREIGN_AREA.containsMatchIn(a)
    }

    /**
     * 审计/自检用：标题是否命中永久黑名单
     */
    fun isBlacklisted(title: String): Boolean {
        return TITLE_BLACKLIST.containsMatchIn(normTitle(title))
    }

    /**
     * 复查页用：归一化后 ≥12 字的题名，"这一条要盯一眼"的信号。
     * 依据是实测——库内 876 条活条目最长题名 11 字，≥12 字一条没有；而撞进来的网文短剧
     * 题名（"携女和离，我转身嫁给大将军"那一族）恰好长在这个区间。
     * **只标不拒**：它不参与任何入库判定，红线判据一条没变。
     */
    fun isLongTitle(title: String): Boolean = normTitle(title).length >= LONG_TITLE_CHARS

    /**
     * 清退迁移用：标题是否为赛事录像。闸门与存量清扫共用这一份词表，不在 SQL 里抄第二遍，
     * 免得两处口径日后各自漂移（漏扫的赛事行会一直挂在设备上）
     */
    fun isSportsTitle(title: String): Boolean = SPORT_TITLE.containsMatchIn(normTitle(title))

    /**
     * 清退迁移用：标题是否为预告物料。同样与闸门共用一份词表，不在 SQL 里抄第二遍
     */
    fun isTrailerTitle(title: String): Boolean = TRAILER_TITLE.containsMatchIn(normTitle(title))
}
