package com.redtv.tv

import com.redtv.tv.core.spider.SynopsisGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * 同名异物闸门：判据是 assets/douban_synopsis.tsv（豆瓣片单简介）。
 * 用例取自真实翻车现场——灵与肉(1992 台湾片)、猎人(威廉达福片)、穿越烽火线(2030 科幻片) 都曾被当成红色剧入库。
 */
class SynopsisGateTest {

    private fun norm(s: String) = SynopsisGate.normalize(s)

    private val refs = mapOf(
        "灵与肉" to norm("1980年代初，天大地大的右派分子许灵均被下放到西北草原的牧民中改造"),
        "潜伏" to norm("1945年，正是抗日战争接近尾声之际，国、共、日三方的角力日趋激烈"),
        "猎人" to norm("1949年解放初期，西南山区的解放军小分队进山剿匪，与土匪斗智斗勇")
    )

    /** 随 APK 预置的参考表：测试工作目录是 app 模块目录 */
    private fun shippedRefs(): Map<String, String> {
        val file = listOf("src/main/assets/douban_synopsis.tsv", "app/src/main/assets/douban_synopsis.tsv")
            .map { File(it) }
            .firstOrNull { it.exists() }
            ?: error("找不到 douban_synopsis.tsv，测试工作目录异常: ${System.getProperty("user.dir")}")
        val lines = file.readLines().filter { it.isNotBlank() }
        assertTrue("参考表条目过少: ${lines.size}", lines.size > 1000)
        val out = HashMap<String, String>()
        for ((i, line) in lines.withIndex()) {
            val tab = line.indexOf('\t')
            assertTrue("第${i + 1}行缺简介列", tab > 0 && tab < line.length - 1)
            val key = norm(line.substring(0, tab))
            val text = norm(line.substring(tab + 1))
            assertTrue("第${i + 1}行归一化剧名为空", key.isNotEmpty())
            assertTrue("第${i + 1}行参考简介过短: $key", text.length >= 20)
            assertTrue("第${i + 1}行剧名重复: $key", out.put(key, text) == null)
        }
        return out
    }

    @Test
    fun `简介与片单同名条目零重合时判同名异物`() {
        assertTrue(
            SynopsisGate.rejects(
                norm("灵与肉"),
                norm("绍安从师学雕塑，不知不觉中迷恋上年轻的师母，在雕塑创作中常常幻想抚摸师母的身体来得到灵感"),
                refs
            )
        )
        assertTrue(
            SynopsisGate.rejects(
                norm("猎人"),
                norm("为研发新药，一个猎人受红叶医药公司委托，踏上了捕获塔斯马尼亚虎的旅程"),
                refs
            )
        )
    }

    @Test
    fun `简介与片单同名条目有重合时放行`() {
        assertFalse(
            SynopsisGate.rejects(norm("灵与肉"), norm("上世纪八十年代，许灵均被下放到西北牧场劳动，牧民们的善良让他找到了活下去的意义"), refs)
        )
        assertFalse(
            SynopsisGate.rejects(norm("潜伏"), norm("1945年抗日战争接近尾声，军统情报处成员余则成受命前往南京刺杀叛徒"), refs)
        )
    }

    @Test
    fun `片单里没有的同名来件一律放行`() {
        assertFalse(SynopsisGate.rejects(norm("某部片单外的红色剧"), norm("一支游击队在敌后炸毁日军军列，缴获大批弹药"), refs))
    }

    @Test
    fun `简介过短不构成证据`() {
        assertFalse(SynopsisGate.rejects(norm("灵与肉"), norm("暂无简介"), refs))
        assertFalse(SynopsisGate.rejects(norm("灵与肉"), "", refs))
    }

    @Test
    fun `归一化只留汉字字母数字并小写`() {
        assertEquals("潜伏1945", norm("《潜伏》(1945)"))
        assertEquals("gba特工", norm("G.B.A 特工"))
    }

    // ---- 空简介闸门（用户原话"简介为空直接不要"） ----

    @Test
    fun `空字段与源站占位文案一律拒收`() {
        assertTrue(SynopsisGate.rejectsBlankSynopsis(null))
        assertTrue(SynopsisGate.rejectsBlankSynopsis(""))
        assertTrue(SynopsisGate.rejectsBlankSynopsis("   "))
        // 预置库实测 19 条活条目带的就是这句火狐默认文案
        assertTrue(SynopsisGate.rejectsBlankSynopsis("暂无简介"))
        assertTrue(SynopsisGate.rejectsBlankSynopsis("该片暂无简介"))
        assertTrue(SynopsisGate.rejectsBlankSynopsis("这部剧目前无任何剧情简介"))
        assertTrue(SynopsisGate.rejectsBlankSynopsis("本剧暂无资料"))
    }

    @Test
    fun `真给了内容的简介不归这道闸门管`() {
        // 预置库里那条 13 字的短句简介是真文案，不是占位——它同时也是同名异物闸的"过短不作证据"区
        assertFalse(SynopsisGate.rejectsBlankSynopsis("弘扬正气 歌颂保家卫国的情怀"))
        assertFalse(SynopsisGate.rejectsBlankSynopsis("1945年，抗日战争接近尾声，三方角力日趋激烈"))
    }

    @Test
    fun `预置参考表挡住真实同名异物`() {
        val shipped = shippedRefs()
        // 全部取自片库墓碑行的实际简介：当年靠黑名单和分类器都没挡住的那批同名异物
        val 同名异物 = listOf(
            "灵与肉" to "绍安从师学雕塑不知不觉中迷恋上年轻的师母在雕塑创作中常常幻想抚摸师母的身体来得到灵感为此他深感不安决定离开不料师傅却有了情人并设计陷害他和师母於是一切最终沉沦在肉体和慾望之中",
            "猎人" to "为研发新药一个猎人威廉达福饰演受红叶医药公司委托踏上了捕获濒临绝灭的物种塔斯马尼亚虎的旅程寄宿在壮阔的塔斯马尼亚平原上一个男主人外出失踪半年的三口之家中猎人在苦苦搜猎之余和女主人还",
            "穿越烽火线" to "2030年kon游戏公司首席研发博士崔发明了一款神经体感系统martina通过神经系统连接大脑让虚拟游戏变为现实",
            "黎明" to "gyrgyfehér是匈牙利电影长镜头学派的另一位大师级导演与杨索属同代人可惜他的作品很少而且极难看到ifyouliketoseewhatmoviesarereallyabouti",
            "战火连天" to "本片是有何志强执导理查德哈里森与麦克阿波特主演的动作电影",
            "螳螂" to "由一代武打巨匠刘家良师傅执导又一功夫之作螳螂当年有刘家辉黄杏秀李丽丽及姜大卫坐阵演出为观众活现螳螂拳法故事背景于清朝清官之子韦风姜大卫饰为了到田家找出叛变之实据遇上了田家孙女芝芝黄",
            "天行健" to "晚清末年社会动荡深宫之中文渊阁里净坛密藏宝图失窃为争夺这份几乎能改天换地的宝藏各方势力蠢蠢欲动而曾经的御前带刀侍卫门三刀也被内务府派遣寻回宝图并揪出背后势力此时天津大沽县内一家客栈",
            "铁血将军" to "烽火连天战事连连朝廷下令训练一批骁勇善战的将士与贼兵抗衡训练非常的艰辛但是这帮被训练的将士斗志涣散寻花问柳他们能否克服种种困难磨练成抗敌勇士外有贼兵虎视眈眈内有卖国贼通风报信内忧外",
            "最后一战" to "在一个不知名的小岛上一群为数不少的工人被迫从事着最原始的体力劳动工头将一种特制的药物混进工人的饮品中令其体力增强以达到高生产率的目的新来的保安队长发现了这一切在医生jojo的配合下",
            "追踪者" to "刘小美因借高利贷被胁逼自杀其好友严明为给小美报仇采取非法手段绑架了非法贷款犯罪团伙经理王勇的女儿钱静和刑警队长周伟强的女儿周晴周伟强为救女儿和钱静与犯罪团伙斗智斗勇深入虎穴成功解救",
            "抉择" to "冬夜成千上万名中阳纺织集团公司的上访职工聚集在公司大院他们冲破保安的阻拦蜂拥着要在当夜到市政府去讨个说法为企业一年多的停工停产停发工资市长李高成得悉这一情况连夜赶到事发现场他倾听了",
            "黎明之前" to "影片讲述了著名奥地利作家斯蒂芬茨威格遭纳粹驱逐后在纽约巴西等地的流亡之旅茨威格出身富裕犹太家庭在三十岁时就已然成为了赫赫有名的文学大师作品远销海内外但继纳粹上台后书作先后在德国奥地"
        )
        for ((title, desc) in 同名异物) {
            assertTrue("预置表挡不住同名异物《$title》", SynopsisGate.rejects(norm(title), norm(desc), shipped))
        }
    }

    @Test
    fun `重合度只有一两个二元组的薄边正片不得被误拒`() {
        val shipped = shippedRefs()
        // 取自现库活条目，且都只重合 1~2 个二元组——阈值的安全边界，缩表或改归一化规则就会翻车
        val 薄边正片 = listOf(
            "遍地狼烟" to "电影遍地狼烟同名小说出自网络知名作家菜刀姓李李晓敏之手网络付费总点击量超过3千万曾参选第八届茅盾文学奖成功跻身81部入围作品牧良逢何润东饰牧良逢是一个生长在湖南怀化市一个名叫风铃渡镇上的山里孩子无父无母从",
            "激战" to "过气香港拳王程辉张家辉饰在拳坛没落后沉迷赌博负债累累为躲避追债人逃亡澳门在合租房中程辉遇到了一对母女这名母亲梅婷饰患有精神病小女孩李馨巧饰不但要上学还要照顾妈妈程辉和小女孩很投缘两人时常扮成小动物排演小品逗",
            "数风流人物" to "五四运动爆发后李大钊陈独秀等人探讨中国的危局和出路提出用马克思主义拯救中国的主张中共一大在南湖游船上召开毛泽东等十三位代表怀揣改造中国的共同目标走到了一起会后各奔东西像一把种子撒向中国广袤的土地随后周恩来蔡和森向警予瞿秋白等相继成为党的领导骨干以毛泽东为主要代表的早期中国共产党人始终坚持初心历经数十年艰难曲折前仆后继浴血奋战终于在1949年10月1日登上北京",
            "捍卫者" to "一九三七年八月三十一日淞沪会战中姚子青奉命率部五百余人守卫宝山县城日军为扩大登陆地域对宝山进行了海陆空协同的疯狂攻击在装备落后地势不利没有援军的情况下智勇双全的姚子青带领全营以寡敌众坚守孤城灵活运用战术战略从主动出击攻袭敌军到固守阵地顽强抵御七日内击退了日军一次又一次的进攻全营五百余人先后战死沙场九月七日日军破城姚子青率残部二十余人在城内展开激烈巷战最终壮烈殉国",
            "断桥" to "讲述了一个从家乡做生意城市打工的女人在丈夫遭遇不幸后经历了",
            "恰同学少年" to "本片讲述了一群从事艺术的文艺青年的生存状态嘉男赵燕国彰饰姗",
            "面具" to "在社会的角落蜗居着一群假面人他们居心叵测戴着假面具利用人们的善良和人类身身的弱点采取诱惑欺诈制作假象等手段设置了形形色色的骗局严重地危害了社会稳定和侵犯了广大民众的利益本剧采用系列剧的形式描术了8个不同类",
            "秋蝉" to "从小被日本人抚养长大的林小庄就职于上海日军司令部在一次偶然中被裹挟进与伪装身份的女同事石原凉子息息相关的抗日救国事件经历生死后幡然觉醒毅笨投身革命終与秋蝉井肩共同奔赴革命事业",
            "特种兵之深入敌后" to "特种兵之深入敌后是由永洲影业传媒北京股份有限公司出品谭俏执导李宗翰领衔主演羿坤甘露张志坚缪婷茹黄品沅等联合主演的抗战剧该剧讲述了中缅边境的战场一只四人组成的国民党特战小组深入敌后一次次摧毁敌人侵略的企图和阴谋的故事该剧于2018年3月24日在湖南电影频道首播本剧于2018年11月26日在浙江卫视中国蓝周播剧场上星播出",
            "英雄" to "战国末期燕赵楚韩魏齐秦七雄并起惟秦国最为强大急欲吞并六国一统天下秦王陈道明因此成为六国大敌各地不同的刺秦故事一直在上演其中赵国刺客残"
        )
        for ((title, desc) in 薄边正片) {
            assertFalse("预置表误拒《$title》", SynopsisGate.rejects(norm(title), norm(desc), shipped))
        }
    }

    /**
     * 回填收集器：只认点名的剧名、原文原样收（不归一化——标点是要给老人看的）、
     * 同一剧名取首条、脏行跳过、薄文案不收。
     */
    @Test
    fun `回填只收点名的剧名并保留总表原文`() {
        val wanted = setOf(norm("我的团长我的团"), norm("江姐"))
        val first = "1942年，中国远征军入缅作战，一群乌合之众在野人山里熬过了整个雨季。"
        val into = HashMap<String, String>()
        SynopsisGate.collectRawSynopsis("我的团长我的团\t$first", wanted, into)
        SynopsisGate.collectRawSynopsis("我的团长我的团\t后面这条再长也不该顶掉先收的那条简介", wanted, into)
        SynopsisGate.collectRawSynopsis("江姐\t重庆解放前夕，地下党在渣滓洞里坚持斗争，刊物传到狱中。", wanted, into)
        SynopsisGate.collectRawSynopsis("无人点名的条目\t这条根本没被点名，凭什么进回填表里来", wanted, into)
        SynopsisGate.collectRawSynopsis("这一行压根就没有制表符所以必须跳过", wanted, into)
        assertEquals(2, into.size)
        assertEquals(first, into[norm("我的团长我的团")])
    }

    @Test
    fun `总表里的薄文案不作回填材料`() {
        val key = norm("江姐")
        val into = HashMap<String, String>()
        SynopsisGate.collectRawSynopsis("江姐\t暂无简介", setOf(key), into)
        SynopsisGate.collectRawSynopsis("江姐\t\t", setOf(key), into)
        assertTrue("占位或过短文案被当成简介回填了: $into", into.isEmpty())
    }

    /**
     * 预置库空/占位简介的活条目：回填前先确认"总表有货"，回填后确认"库里已无空简介"。
     * 直接只读打开 assets/redtv.db 会长出 -wal/-shm 被打进 APK，所以走副本。
     */
    @Test
    fun `预置库空简介条目在总表全部有货且已回填`() {
        val assets = listOf("src/main/assets", "app/src/main/assets")
            .map { File(it) }
            .firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录，测试须从 app 模块根跑")
        val refs = HashMap<String, String>()
        File(assets, "douban_synopsis.tsv").readLines().filter { it.isNotBlank() }.forEach { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEach
            val key = norm(line.substring(0, tab))
            val text = line.substring(tab + 1).trim()
            if (key.isNotEmpty() && text.length >= 20) refs.putIfAbsent(key, text)
        }

        val copy = File.createTempFile("redtv-backfill", ".db").apply { deleteOnExit() }
        File(assets, "redtv.db").copyTo(copy, overwrite = true)
        val blanks = ArrayList<Pair<String, String>>()
        DriverManager.getConnection("jdbc:sqlite:" + copy.path.replace('\\', '/')).use { c ->
            c.prepareStatement(
                "SELECT title, description FROM tb_video WHERE deleted = 0 AND IFNULL(LENGTH(description), 0) <= 30"
            ).use { ps ->
                ps.executeQuery().let { rs ->
                    while (rs.next()) {
                        val desc = rs.getString(2) ?: ""
                        if (SynopsisGate.rejectsBlankSynopsis(desc)) blanks.add(rs.getString(1) to desc)
                    }
                }
            }
        }
        for ((title, desc) in blanks) {
            assertNotNull("《$title》的简介(${desc})已非空简介口径，不该出现在候选里", refs[norm(title)])
        }
        assertEquals("预置库仍有条目简介为空或占位文案，v18 回填没落地", emptyList<String>(), blanks.map { it.first })
    }
}
