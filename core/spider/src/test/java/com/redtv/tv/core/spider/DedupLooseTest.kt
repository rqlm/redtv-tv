package com.redtv.tv.core.spider

import com.redtv.tv.core.common.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 去重盲区修复（DEDUP-FIX，2026-10-12 用户批准的附一 a+b+c）的语义矩阵。
 * 每条样本都来自设备真库快照（dev-0128.db）的实际字段，只把巨型简介截成 30+ 字等长文本。
 * 真实数据全量回放见 DedupReplayFixtureTest。
 */
class DedupLooseTest {

    private val d30a = "故事发生在抗战时期，日军铁蹄肆虐中原，游击队与敌人展开了殊死较量。"
    private val d30b = "这部戏以一座小城为背景，讲述地下党在敌营中潜伏多年的惊险故事。"
    private val d30c = "一九四五年的山东南部枣庄矿区，工人们在日寇的压迫下奋起反抗保家卫国。"

    private fun same(
        t1: String, y1: String?, a1: String?, c1: String?, d1: String?,
        t2: String, y2: String?, a2: String?, c2: String?, d2: String?
    ): Boolean = VideoNormalizer.isSameVideoLoose(t1, y1, a1, c1, d1, t2, y2, a2, c2, d2)

    // ---- looseTitle：题名剥后缀 ----

    @Test
    fun `尾部年份与字段年份一致时剥掉`() {
        assertEquals("战火连天", VideoNormalizer.looseTitle("战火连天2014", "2014"))
        assertEquals("特工任务", VideoNormalizer.looseTitle("特工任务2023", "2023"))
        assertEquals("破密", VideoNormalizer.looseTitle("破密2024", "2024"))
        assertEquals("暗算", VideoNormalizer.looseTitle("暗算 2006", "2006"))
        assertEquals("毒刺", VideoNormalizer.looseTitle("毒刺 (2010)", "2010"))
        assertEquals("勇者无敌", VideoNormalizer.looseTitle("勇者无敌2009", "2009"))
    }

    @Test
    fun `版本词后缀剥掉`() {
        assertEquals("光荣时代", VideoNormalizer.looseTitle("光荣时代网络版", "2019"))
        assertEquals("外交风云", VideoNormalizer.looseTitle("外交风云网络版", null))
        assertEquals("风筝", VideoNormalizer.looseTitle("风筝 未删减版", "2017"))
        assertEquals("风筝", VideoNormalizer.looseTitle("风筝网络版", null))
    }

    @Test
    fun `正名内嵌年份与字段年份不符时不剥`() {
        assertEquals("兵变1929", VideoNormalizer.looseTitle("兵变1929", "2014"))
        assertEquals("兵变1938", VideoNormalizer.looseTitle("兵变1938", "2006"))
        assertEquals("利剑1927", VideoNormalizer.looseTitle("利剑1927", "2025"))
        assertEquals("大宅门1", VideoNormalizer.looseTitle("大宅门1", "2001"))
        assertEquals("解放2", VideoNormalizer.looseTitle("解放2", "1951"))
    }

    @Test
    fun `括号是内容不是后缀且纯年份题不剥空`() {
        assertEquals("毛泽东下部", VideoNormalizer.looseTitle("毛泽东(下部)", "2013"))
        assertEquals("1984", VideoNormalizer.looseTitle("1984", "1984"))
        assertEquals("雪豹", VideoNormalizer.looseTitle("雪豹", "2010"))
    }

    // ---- isSameVideoLoose：五个命中桶 ----

    @Test
    fun `七条变体全部靠剥名加年同命中`() {
        assertTrue(same("战火连天2014", "2014", "中国大陆", "抗战", "剧情简介暂缺，敬请期待",
            "战火连天", "2014", "大陆", "抗战", d30a))
        assertTrue(same("特工任务2023", "2023", "中国大陆", "谍战", d30b,
            "特工任务", "2023", "中国大陆", "谍战", d30a))
        assertTrue(same("破密2024", "2024", "中国大陆", "谍战", d30b,
            "破密", "2024", "中国大陆", "谍战", d30a))
        assertTrue(same("暗算 2006", "2006", "中国大陆", "革命历史", d30b,
            "暗算", "2006", "大陆", "谍战", d30a))
        assertTrue(same("毒刺 (2010)", "2010", "中国大陆", "谍战", d30b,
            "毒刺", "2010", "大陆", "谍战", d30a))
        assertTrue(same("勇者无敌2009", "2009", "中国大陆", "谍战", d30b,
            "勇者无敌", "2009", "大陆", "谍战", d30a))
        assertTrue(same("光荣时代网络版", "2019", "中国大陆", "谍战", d30b,
            "光荣时代", "2019", "中国大陆", "谍战", d30a))
    }

    @Test
    fun `魔都无年份条目靠地区分类降级命中`() {
        assertTrue(same("外交风云网络版", null, "中国大陆", "革命历史", d30b,
            "外交风云", "2019", "中国大陆", "革命历史", d30a))
        assertTrue(same("外交风云网络版", null, "中国大陆", "革命历史", d30b,
            "外交风云", null, "中国大陆", "革命历史", d30a))
    }

    @Test
    fun `异题同文案对命中`() {
        assertTrue(same("北京以南", null, "中国大陆", "抗战", d30c,
            "铁马豪情的日子", null, "中国大陆", "抗战", d30c))
        assertTrue(same("外交风云网络版", null, "中国大陆", "革命历史", d30a,
            "外交风云", null, "中国大陆", "革命历史", d30a))
    }

    @Test
    fun `剥名命中需要年份佐证或年份缺失`() {
        assertTrue(same("英雄虎胆", "2006", "中国", "抗战", d30a,
            "英雄虎胆2006", "2006", "大陆", "抗战", d30a))
        assertTrue(same("红色使命2019", "2019", "中国大陆", "革命历史", d30c,
            "红色使命", null, "中国大陆", "革命历史", d30c))
    }

    // ---- 负样本：守卫与放行 ----

    @Test
    fun `不同年份的版本对不被剥名连坐`() {
        // 铁道游击队(2005) 与 铁道游击队1985：简介文案近乎相同（归一同），但年份都非空且不同
        assertFalse(same("铁道游击队", "2005", "中国大陆", "抗战", d30c,
            "铁道游击队1985", "1985", "大陆", "抗战", d30c + "。"))
        assertFalse(same("敌营十八年", "2008", "大陆", "抗战", d30a,
            "敌营十八年1981", "1981", "大陆", "革命历史", d30c))
        assertFalse(same("潜伏", "2008", "大陆", "谍战", d30a,
            "潜伏2009", "2009", "中国大陆", "谍战", d30c))
        // 最尖的一条：简介归一后逐字同、剥名后也同，但两边年份都非空且不同 —— 守卫必须压住
        assertFalse(same("潜伏2009", "2009", "中国大陆", "谍战", d30c,
            "潜伏2008", "2008", "中国大陆", "谍战", d30c))
    }

    @Test
    fun `正名内嵌年份的不同剧不互撞`() {
        assertFalse(same("兵变1929", "2014", "中国大陆", "革命历史", d30a,
            "兵变1938", "2006", "大陆", "革命历史", d30c))
    }

    @Test
    fun `上下部与同题异叙不误合`() {
        assertFalse(same("毛泽东", "2013", "中国大陆", "革命历史", d30a,
            "毛泽东(下部)", "2013", "中国大陆", "革命历史", d30b))
        assertFalse(same("侦探成旭之千年迷局", "2008", "大陆", "革命历史", d30a,
            "侦探成旭之龙城岁月", "2008", "大陆", "革命历史", d30b))
        assertFalse(same("小兵张嘎", "1963", "中国大陆", "抗战", d30a,
            "小兵张嘎", "2004", "中国大陆", "抗战", d30b))
    }

    @Test
    fun `旧三取二行为原样保留`() {
        assertTrue(same("亮剑", "2005", null, null, null,
            "亮剑", "2005", "大陆", "抗战", d30b))
        assertTrue(same("激战", null, null, null, d30a,
            "激战", null, "大陆", "抗战", d30a))
        assertTrue(same("血色迷雾", "2008", null, null, d30a,
            "血色迷雾", "2009", null, null, d30a))
    }
}
