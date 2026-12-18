package com.redtv.tv.core.common

import com.redtv.tv.core.common.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 红色内容底线分类器——项目最高业务约束，逐条锁死判定链行为
 */
class VideoNormalizerTest {

    // ---- classify：分类判定链 ----

    @Test
    fun `classify 标题命中抗战关键词`() {
        assertEquals("抗战", VideoNormalizer.classify("亮剑", "国产剧", "大陆"))
    }

    @Test
    fun `classify 关键词优先级 抗战先于谍战`() {
        // "红色电波"同时含抗战词(电波)与谍战词(红色电波)，按声明顺序抗战胜出
        assertEquals("抗战", VideoNormalizer.classify("红色电波", "", ""))
    }

    @Test
    fun `classify 来源分类词参与判定`() {
        assertEquals("抗战", VideoNormalizer.classify("山河岁月", "抗战片", "大陆"))
    }

    @Test
    fun `classify 无关键词但来源为战争时兜底抗战`() {
        assertEquals("抗战", VideoNormalizer.classify("山河岁月", "战争", "大陆"))
    }

    @Test
    fun `classify 简介有专属分类时不被来源的战争标签抢走`() {
        // 源站"战争"标签涵盖抗美援朝/剿匪/解放战争，简介兜底必须先跑，否则全部错归成"抗战"
        assertEquals("抗美援朝", VideoNormalizer.classify("山河岁月", "战争", "大陆", "志愿军跨过鸭绿江投入战斗"))
        assertEquals("解放战争", VideoNormalizer.classify("边寨风云", "战争", "大陆", "解放初期军民进山剿匪"))
    }

    @Test
    fun `classify 敌人实体与战役专名标题级命中`() {
        assertEquals("抗战", VideoNormalizer.classify("中国远征军", "", ""))
        assertEquals("抗战", VideoNormalizer.classify("卢沟桥烽火", "", ""))
        assertEquals("抗战", VideoNormalizer.classify("特高课在行动", "", ""))
    }

    @Test
    fun `classify 简介级敌人实体词命中`() {
        assertEquals("抗战", VideoNormalizer.classify("村口故事", "剧情", "大陆", "宪兵队与特高课在沦陷区反复清乡"))
        assertEquals("抗战", VideoNormalizer.classify("村口故事", "剧情", "大陆", "九一八后东北抗联转入密林"))
    }

    @Test
    fun `classify 标题无词时简介强信号兜底`() {
        val desc = "1942年日军对华北发动大扫荡，游击队转入地道战"
        assertEquals("抗战", VideoNormalizer.classify("村口故事", "剧情", "大陆", desc))
    }

    @Test
    fun `classify 简介含言情排除词时不走兜底`() {
        val desc = "一对情侣在都市的甜宠爱情故事"
        assertNull(VideoNormalizer.classify("村口故事", "剧情", "大陆", desc))
    }

    @Test
    fun `classify 黑名单优先于关键词命中`() {
        // "鬼子来了"含抗战词"鬼子"，但属人工判定非红色，永久拒绝
        assertNull(VideoNormalizer.classify("鬼子来了", "剧情", "大陆"))
    }

    @Test
    fun `classify 言情排除词否决命中词`() {
        // "战火中的恋爱"含抗战词"战火"，但命中排除词"恋爱"
        assertNull(VideoNormalizer.classify("战火中的恋爱", "剧情", "大陆"))
    }

    /**
     * 2026-10-19 用户点名清退《穿书末世我靠系统囤货逆袭第四季》：自动采集爬上来的网文短剧，
     * 靠来源自报"抗战"过的分类器（设备「全部影视」里可见，预置片库没有这一行）。
     * 拦后续只靠墓碑不够——同族标题换一套说辞就会再进来一次（v10/v16 都吃过这个亏），
     * 所以收它的体裁自陈"穿书 / 末世 / 囤货"进排除词。三词的连坐实况不靠这里口头保证，
     * 由 RedLineWordCollateralTest 拿真实片库逐词核
     */
    @Test
    fun `网文囤货短剧即便来源自报抗战也判非红色`() {
        assertNull(VideoNormalizer.classify("穿书末世我靠系统囤货逆袭第四季", "抗战", "大陆"))
        assertNull(VideoNormalizer.classify("末世囤货我能活到最后", "战争", "大陆"))
        assertNull(
            VideoNormalizer.classify("穿书后我靠囤货逆袭", "剧情", "大陆",
                "日军扫荡那夜，她靠随身空间囤下的粮撑过一冬")
        )
    }

    @Test
    fun `classify 境外产地一票否决`() {
        assertNull(VideoNormalizer.classify("中途岛海战", "战争", "美国"))
    }

    @Test
    fun `classify 非红色返回 null`() {
        assertNull(VideoNormalizer.classify("家有儿女", "喜剧", "大陆"))
    }

    @Test
    fun `classify 谍战关键词命中`() {
        assertEquals("谍战", VideoNormalizer.classify("潜伏", "国产剧", "大陆"))
    }

    @Test
    fun `classify 抗美援朝独立命中`() {
        assertEquals("抗美援朝", VideoNormalizer.classify("上甘岭", "电影", "大陆"))
    }

    @Test
    fun `classify 简介里的潜伏不再单独放行`() {
        // 三部凭"潜伏"混进来的无关剧：剧名与来源分类都不含红色信号
        assertNull(
            VideoNormalizer.classify("我不是大师", "大陆剧", "中国大陆",
                "上官诚明全家惨遭天相派设局灭门，他化名潜伏，以牙还牙，一路揭露骗术黑幕。")
        )
        assertNull(
            VideoNormalizer.classify("法医秦明之天谴者", "大陆剧", "中国大陆",
                "法医秦明循迹发现致幻剂与神秘来信，潜伏在案件背后的真凶逐渐浮出水面。")
        )
        assertNull(
            VideoNormalizer.classify("假面良人", "大陆剧", "中国大陆",
                "戏班孤女潜伏复仇，识破计划后将计就计搅动局势，联手瓦解匪帮。")
        )
    }

    @Test
    fun `classify 简介强信号词仍然放行`() {
        assertEquals("谍战",
            VideoNormalizer.classify("江城雾", "大陆剧", "中国大陆",
                "1949年前夜，地下党潜伏在军统站内部，用特务电台把城防情报送出去。")
        )
    }

    // ---- 赛事录像：只认标题，不下简介 ----

    @Test
    fun `classify 赛事录像凭标题即拒`() {
        assertNull(VideoNormalizer.classify(
            "10月2日25-26赛季贵州村超国际足球赛第2轮南昌满天星足球队VS柬埔寨四季花明星足球队",
            "电影", "大陆"))
        assertNull(VideoNormalizer.classify("CBA常规赛第12轮辽宁本钢VS广东东莞大益", "国产剧", "大陆"))
        assertNull(VideoNormalizer.classify("2026世界杯亚洲区预选赛 中国VS日本", "电影", ""))
    }

    // ---- 预告物料：用户原话"影视名称带有 预告片 的全部过滤掉"，同样只认标题 ----

    @Test
    fun `classify 名称带预告片凭标题即拒`() {
        assertNull(VideoNormalizer.classify("八面埋伏2026（预告片）", "电影", "大陆"))
        assertNull(VideoNormalizer.classify("破晓预告片", "国产剧", "中国大陆"))
        // 撞了红色剧名字的预告一样不收：名称里带"预告片"就不是剧
        assertNull(VideoNormalizer.classify("我的团长我的团 预告片", "", "中国大陆", "1942 年滇西抗日"))
    }

    @Test
    fun `classify 预告片一词不拦简介`() {
        // 简介里提到"预告片"的红色剧不能跟着一起拒：这张表不下进简介判定。
        // 用例沿用《小楼又东风》那条真简介，只在末尾追加一句带"预告片"的描述
        assertEquals("谍战",
            VideoNormalizer.classify("小楼又东风", "大陆剧", "中国大陆",
                "上海名媛吕晗芝因父亲被汉奸杀害，家道中落，从此走上了抗战的道路。" +
                    "高晨实际上是中共地下党的情报人员。剧组发布的预告片里也有这段戏。")
        )
    }

    @Test
    fun `classify 南昌裸词不再放行但南昌起义照旧`() {
        // 城市名单独不能证明是革命题材：源站的球队名里就带着它
        assertNull(VideoNormalizer.classify("南昌满天星足球队热身赛集锦", "", "大陆"))
        assertEquals("革命历史", VideoNormalizer.classify("南昌起义", "", "大陆"))
    }

    @Test
    fun `classify 赛事词不拦简介`() {
        // 《小楼又东风》简介里有"两大敌对阵营"，赛事词一旦下进简介判定就会把它拒了
        assertEquals("谍战",
            VideoNormalizer.classify("小楼又东风", "大陆剧", "中国大陆",
                "上海名媛吕晗芝因父亲被汉奸杀害，家道中落，从此走上了抗战的道路。" +
                    "与吕晗芝命运紧密相关的两个男人，却分别属于两大敌对阵营，" +
                    "高晨实际上是中共地下党的情报人员，韩寿民曾是国民党军统优秀特工。")
        )
    }

    @Test
    fun `乱世三美人 已进永久黑名单`() {
        assertTrue(VideoNormalizer.isBlacklisted("乱世三美人"))
        assertNull(VideoNormalizer.classify("乱世三美人", "", "大陆",
            "电视剧由小说《胭脂河》改编，以抗日战争后期为历史背景，以三位风尘女子的爱情故事为主线，" +
                "反映了当时纷繁复杂的战乱生活，地处大后方的山城也危机四伏。"))
    }

    // ---- normTitle：归一化 ----

    @Test
    fun `normTitle 繁体转简体`() {
        assertEquals("亮剑", VideoNormalizer.normTitle("亮劍"))
    }

    @Test
    fun `normTitle 去空格符号并小写化`() {
        assertEquals("亮剑全集", VideoNormalizer.normTitle("亮 剑【全集】"))
        assertEquals("c9agent", VideoNormalizer.normTitle("C9 Agent"))
    }

    @Test
    fun `normTitle 空白输入返回空串`() {
        assertEquals("", VideoNormalizer.normTitle("   "))
    }

    // ---- dedupKey / cleanYear ----

    @Test
    fun `dedupKey 合法年份参与指纹`() {
        assertEquals("亮剑|2005", VideoNormalizer.dedupKey("亮剑", " 2005 "))
    }

    @Test
    fun `dedupKey 非法年份置空但保留分隔符`() {
        assertEquals("亮剑|", VideoNormalizer.dedupKey("亮剑", "0"))
    }

    @Test
    fun `dedupKey 繁简同题同年指纹一致`() {
        assertEquals(VideoNormalizer.dedupKey("亮剑", "2005"), VideoNormalizer.dedupKey("亮劍", "2005"))
    }

    @Test
    fun `cleanYear 仅四位数字合法`() {
        assertEquals("2005", VideoNormalizer.cleanYear("2005"))
        assertNull(VideoNormalizer.cleanYear("200"))
        assertNull(VideoNormalizer.cleanYear(""))
        assertNull(VideoNormalizer.cleanYear("abcd"))
    }

    // ---- isSameVideo 三项两同 ----

    @Test
    fun `isSameVideo 同名同简介异年份判为重复`() {
        val desc = "1945年抗战胜利后部队南下剿匪，连长肖大雷奉命改编地方武装。"
        assertTrue(VideoNormalizer.isSameVideo("血色迷雾", "2008", desc, "血色迷雾", "2009", desc))
    }

    @Test
    fun `isSameVideo 同名同年判为重复`() {
        assertTrue(VideoNormalizer.isSameVideo("亮剑", "2005", null, "亮剑", "2005", "别的简介"))
    }

    @Test
    fun `isSameVideo 异名异年仅同简介不算重复`() {
        val desc = "一支敌后武工队在华北平原与日军斗智斗勇的故事，规模不大却战果赫赫。"
        assertFalse(VideoNormalizer.isSameVideo("平原游击队", "1955", desc, "地道战", "1965", desc))
    }

    @Test
    fun `isSameVideo 简介为空时不误伤同年两部剧`() {
        assertFalse(VideoNormalizer.isSameVideo("亮剑", "2005", "", "历史的天空", "2005", null))
    }

    @Test
    fun `isSameVideo 过短简介不计入相同项`() {
        assertFalse(VideoNormalizer.isSameVideo("A剧", "2005", "暂无", "B剧", "2005", "暂无"))
    }

    @Test
    fun `isSameVideo 繁简同名与标点差异不干扰判定`() {
        val d1 = "抗日战争时期，游击队以地道为战场打击日寇。"
        val d2 = "抗日战争时期，游击队以地道为战场打击日寇"
        assertTrue(VideoNormalizer.isSameVideo("亮劍", "2005", d1, "亮剑", "2005", d2))
    }

    // ---- isForeignArea / isBlacklisted ----

    @Test
    fun `isForeignArea 国产产地不误伤`() {
        assertFalse(VideoNormalizer.isForeignArea("中国大陆"))
        assertFalse(VideoNormalizer.isForeignArea("华语"))
        assertFalse(VideoNormalizer.isForeignArea(""))
    }

    @Test
    fun `isForeignArea 境外产地命中`() {
        assertTrue(VideoNormalizer.isForeignArea("美国"))
        assertTrue(VideoNormalizer.isForeignArea("韩国"))
        assertTrue(VideoNormalizer.isForeignArea("日本"))
    }

    @Test
    fun `isBlacklisted 黑名单与繁体归一后判定`() {
        assertTrue(VideoNormalizer.isBlacklisted("鬼子来了"))
        assertFalse(VideoNormalizer.isBlacklisted("亮剑"))
    }

    /** v5 简介全审退库的那批里有两个两字短名：不锚死就会连"剧场故事"这类合法剧名一起拒收 */
    @Test
    fun `短名清退条目锚定整名，不误伤同名前缀的合法剧`() {
        assertTrue(VideoNormalizer.isBlacklisted("剧场"))
        assertTrue(VideoNormalizer.isBlacklisted("猎狐"))
        assertTrue(VideoNormalizer.isBlacklisted("女人花"))
        assertFalse(VideoNormalizer.isBlacklisted("剧场故事"))
        assertFalse(VideoNormalizer.isBlacklisted("猎狐者"))
        assertFalse(VideoNormalizer.isBlacklisted("女人花的季节"))
    }

    /**
     * v5 用裸母名盖住整族，2026-10-11 用户逐个放行被连坐的 5 部（全在豆瓣片单里）。
     * 母名改成锚定整名后只剩本体被拒；"侦探成旭"整词出表——这两个名字不是别人的同族，
     * 是自己被退过又放回来的，留着裸词只会连带判死它俩自己
     */
    @Test
    fun `家族史续作放行，只有本体仍被拒收`() {
        assertTrue(VideoNormalizer.isBlacklisted("闯关东"))
        assertTrue(VideoNormalizer.isBlacklisted("大染坊"))
        assertTrue(VideoNormalizer.isBlacklisted("东北往事之江湖儿女"))
        for (release in listOf(
            "闯关东2", "闯关东前传", "大染坊续",
            "侦探成旭之千年迷局", "侦探成旭之龙城岁月"
        )) {
            assertFalse("《$release》仍被判死", VideoNormalizer.isBlacklisted(release))
        }
    }

    /** v6 人工裁决退的当代军旅与近代题材；《雪豹》本尊要留，只点翻拍名 */
    @Test
    fun `v6 人工裁决条目拒收但不连坐原作`() {
        assertTrue(VideoNormalizer.isBlacklisted("士兵突击"))
        assertTrue(VideoNormalizer.isBlacklisted("绝密543"))
        assertTrue(VideoNormalizer.isBlacklisted("雪豹坚强岁月"))
        assertFalse(VideoNormalizer.isBlacklisted("雪豹"))
        assertFalse(VideoNormalizer.isBlacklisted("生死线"))
    }

    /** 黑名单连简介一起查，所以"黎明""川岛芳子"只能锚死整名：
     *  不锚的话《黎明之前》会被剧名连坐，《东方战场》会因为简介里提到川岛芳子这个历史人物被误拒 */
    @Test
    fun `v8 清退的两部锚死后不连坐别的红色剧`() {
        assertTrue(VideoNormalizer.isBlacklisted("黎明"))
        assertTrue(VideoNormalizer.isBlacklisted("川岛芳子"))
        for (keep in listOf("黎明之前", "黎明决战", "潜伏在黎明之前", "暗夜与黎明", "东方战场", "东方红1949")) {
            assertFalse("《$keep》被误拒", VideoNormalizer.isBlacklisted(keep))
        }
        assertNotNull(VideoNormalizer.classify(
            "东方战场", "", "",
            "1931年至1945年，川岛芳子、土肥原贤二等日本特务在中国策动事变，抗日民族统一战线正式形成。"))
    }

    /** 成语类短名锚死整名：别的红色剧简介里出现"无懈可击""热血青春"不能被误拒 */
    @Test
    fun `成语短名只认整名不认子串`() {
        assertTrue(VideoNormalizer.isBlacklisted("无懈可击"))
        assertFalse(VideoNormalizer.isBlacklisted("无懈可击之高手如林"))
        assertFalse(VideoNormalizer.isBlacklisted("热血青春期的我们"))
        assertFalse(VideoNormalizer.isBlacklisted(
            "讲述了八路军防守工事无懈可击，一群年轻人把热血青春献给了战场"))
    }

    /** 《替身》2026 是"近未来 AI 家庭代管系统"科幻短剧，撞了片单里 1943 哈尔滨谍战剧的名 */
    @Test
    fun `简介自陈近未来体裁的科幻剧凭简介也不收`() {
        assertNull(VideoNormalizer.classify(
            "替身", "", "",
            "近未来，Relate推出MAX家庭代管系统，提供陪护、家务、育儿和情感维系服务。"))
        // 同一个排除词不能顺手挡掉真红色剧：这两部的简介里都没有体裁自陈
        assertEquals("革命历史", VideoNormalizer.classify(
            "永不掉队", "", "",
            "1934年末，红军营长钟华在湘江战役后临危受命，携带关键军事情报突围送达红军主力部队。"))
        assertEquals("抗战", VideoNormalizer.classify(
            "战火连天", "", "",
            "日本人的铁蹄肆虐中原，赵村村民遭到日军中队残忍报复，孤儿贾小枪加入八路军与之对抗。"))
    }

    /** 源站把"贵州村超"足球赛录像当 vod 发，标题里的"南昌满天星足球队"撞上了革命历史的"南昌" */
    @Test
    fun `赛事录像不因撞红色地名而放行`() {
        assertNull(VideoNormalizer.classify(
            "10月2日25-26赛季贵州村超国际足球赛第2轮南昌满天星足球队VS柬埔寨四季花明星足球队", "", "", null))
        assertNull(VideoNormalizer.classify("南昌满天星足球队VS贵阳红润林城足球队", "", "", null))
        // 赛事词只挡赛事，不能顺手挡掉"南昌"本尊和简介里提到南昌起义的红色剧
        assertEquals("革命历史", VideoNormalizer.classify("南昌起义", "", "", null))
        assertEquals("革命历史", VideoNormalizer.classify(
            "破晓出击", "", "",
            "1927年南昌起义打响武装反抗第一枪，红军部队南下途中在苏区根据地与敌军反复血战。"))
    }

    /** 《携女和离，我转身嫁给大将军》(2026) 是古装短剧，靠"大将军"里的"大将"混进革命历史 */
    @Test
    fun `大将军不当开国大将认`() {
        assertNull(VideoNormalizer.classify("携女和离，我转身嫁给大将军", "", "", null))
        assertNull(VideoNormalizer.classify("护国大将军", "", "", null))
        // 收紧的只是"大将军"这个组合，真开国大将戏照收
        assertEquals("革命历史", VideoNormalizer.classify("粟裕大将", "", "", null))
        assertEquals("革命历史", VideoNormalizer.classify("大将许光达", "", "", null))
    }

    /** v16 用户逐条看过详情页判死的三部源站网文短剧：三部进门的路径不一样，一条一个坑 */
    @Test
    fun `源站网文短剧不借谍战或抗战词放行`() {
        // ① 标题里"特工"直接命中谍战一级判定
        assertNull(VideoNormalizer.classify("摄政王的逗比特工王妃不好惹", "谍战", "大陆", "这部红色经典值得一看。"))
        // ② 片名一个关键词都没有，是源站把 type_name 标成"谍战"送进来的
        assertNull(VideoNormalizer.classify("我从闺秀做到禁军统领", "谍战", "大陆", "这部红色经典值得一看。"))
        // ③ 简介里的"地球远征军"撞上抗战兜底词——远征军本身不能收紧，只能靠"修仙"体裁词拦
        assertNull(VideoNormalizer.classify("物理超度修仙界", "", "中国大陆",
            "地球远征军先锋舰坠毁修仙星球，面临凌霄神宫的残酷压迫。指挥官用电磁脉冲破飞剑、重工机甲镇压地脉天灾。"))
        // 体裁词只挡体裁：真抗战剧的简介里出现"远征军""大家闺秀"照收（豆瓣总表《边城》就是这么进的）
        assertEquals("抗战", VideoNormalizer.classify("滇西1944", "", "大陆",
            "中国远征军入缅作战，与日军在滇西反复拉锯。"))
        assertEquals("抗战", VideoNormalizer.classify("边城", "", "大陆",
            "腾冲沦陷后，出身名门的大家闺秀投身抗日，组织救护队抢救伤员。"))
    }
}
