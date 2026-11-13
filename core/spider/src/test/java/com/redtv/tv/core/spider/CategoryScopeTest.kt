package com.redtv.tv.core.spider

import com.redtv.tv.core.common.VideoNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 采集候选分类。
 *
 * 钉住两条实测（2026-10-11，19 站 / 892 个分类名）：
 * 1. 「分类名撞红色关键词」这条路今天一个都命中不了——`classify(分类名, "", "")` 里 `TYPE_WAR`
 *    只检查第二个参数 typeName（生产代码传的是空串），所以连「战争片」都返回 null，
 *    `redTypeIds` 恒为空 ⇒ 每站一直在走"零命中兜底"的全站混排 `listOf(0)`。
 * 2. 19/19 站各有且仅有一个非空国产剧族分类（pagecount 73~2,089，合计 8,322 页），
 *    「战争片」在 19 站全是 pc=0 的空分类，父类「电视剧/连续剧」14/19 站是空的。
 */
class CategoryScopeTest {

    private fun t(id: Int, name: String) = CmsType(id, name)

    @Test
    fun `国产剧族五个名字全收`() {
        listOf("国产剧", "大陆剧", "内地剧", "电视剧", "连续剧").forEach {
            assertTrue("$it 应被认作国产剧族", CategoryScope.isChineseDramaCategory(it))
        }
    }

    @Test
    fun `族名前后空白不影响认得`() {
        assertTrue(CategoryScope.isChineseDramaCategory("  国产剧 "))
    }

    /**
     * 境外剧族靠条目级 isForeignArea 本来就进不来，让它们进候选只是白跑上万次请求；
     * "短剧大全""AI漫剧"这类沾"剧"字的名字必须挡住——网文体裁是红线闸门明确拒收的形态。
     */
    @Test
    fun `境外剧族与动漫综艺电影一律不收`() {
        listOf(
            "欧美剧", "韩国剧", "日韩剧", "日本剧", "泰国剧", "香港剧", "台湾剧", "海外剧", "美剧",
            "AI漫剧", "短剧大全", "国产动漫", "日韩综艺", "电影片", "动作片", "喜剧", "剧情片"
        ).forEach {
            assertFalse("$it 不该进候选", CategoryScope.isChineseDramaCategory(it))
        }
    }

    /** 实测前提本身也要钉住：分类名喂进 classify 判不出红色，所以宽度只能靠显式族名表 */
    @Test
    fun `分类名喂进classify判不出红色_这就是今天恒走全站兜底的原因`() {
        listOf("战争片", "国产剧", "大陆剧", "内地剧", "电视剧", "连续剧").forEach {
            assertEquals("$it 不该被 classify 命中", null, VideoNormalizer.classify(it, "", ""))
        }
    }

    /** 全站混排是今天唯一在跑的那条路，撤掉就是覆盖回退：必须恒在候选末尾 */
    @Test
    fun `族命中后全站混排仍在候选里`() {
        val ids = CategoryScope.candidateTypes(listOf(t(13, "国产剧"), t(12, "战争片"), t(36, "日本剧")))
        assertEquals(listOf(13, 0), ids)
    }

    @Test
    fun `一个族名都没有时只剩全站混排_等于今天的行为`() {
        assertEquals(listOf(0), CategoryScope.candidateTypes(listOf(t(1, "电影"), t(2, "综艺"))))
        assertEquals(listOf(0), CategoryScope.candidateTypes(emptyList()))
    }

    /** 同一站的族分类可能有多个名字都非空（如 国产剧 + 电视剧），都要进候选且各记各的水位线 */
    @Test
    fun `多个族分类一起进候选按typeId排序`() {
        assertEquals(
            listOf(2, 13, 0),
            CategoryScope.candidateTypes(listOf(t(13, "国产剧"), t(2, "电视剧"), t(31, "电影")))
        )
    }

    /** 源站分类表顺序会变（新增分类就插到前面），候选顺序必须按 typeId 稳定 */
    @Test
    fun `候选顺序不随源站分类表顺序抖`() {
        val a = CategoryScope.candidateTypes(listOf(t(26, "国产剧"), t(20, "内地剧")))
        val b = CategoryScope.candidateTypes(listOf(t(20, "内地剧"), t(26, "国产剧")))
        assertEquals(a, b)
        assertEquals(listOf(20, 26, 0), a)
    }

    /** 某站真把 type_id 0 当普通分类用了：不能出现两个 0，也不能挤掉全站混排那一趟 */
    @Test
    fun `重名编号与0号分类不重复`() {
        assertEquals(listOf(11, 0), CategoryScope.candidateTypes(listOf(t(11, "国产剧"), t(11, "国产剧"))))
        assertEquals(listOf(0), CategoryScope.candidateTypes(listOf(t(0, "国产剧"))))
    }

    @Test
    fun `全站混排的识别只看编号`() {
        assertTrue(CategoryScope.isSiteFeed(0))
        assertFalse(CategoryScope.isSiteFeed(13))
    }
}
