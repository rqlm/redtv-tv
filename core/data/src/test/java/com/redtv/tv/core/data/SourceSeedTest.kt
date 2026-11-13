package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SRC-7 补种判据：内置源名册 + "缺哪个补哪个"的纯逻辑。
 *
 * 名册依据 cms-direct.json（2026-10-11 14:47 逐站实测）加本机同日串行复测：
 * 19 站里 5 站与在册源同后端——火狐/电影天堂/百度三站地址原样一致；量子(lzizy1)与非凡(api.ffzyapi)
 * 复测与在册的 cj.lziapi / cj.ffzyapi 同族页 pagecount/total/首两条标题全同，判同一后端不重复接入；
 * 其余 14 站新增。搜索可用性（其中 6 站 wd= 不可用）不参与收不收的判定——用户裁决②：不以"不支持搜索"失败接口。
 */
class SourceSeedTest {

    /** 2026-10-11 前在册的 5 个内置源（设备侧水位线只认得这五个地址） */
    private val legacy = listOf(
        "https://api.apibdzy.com/api.php/provide/vod/",
        "https://hhzyapi.com/api.php/provide/vod/",
        "https://cj.ffzyapi.com/api.php/provide/vod/",
        "https://caiji.dyttzyapi.com/api.php/provide/vod/",
        "https://cj.lziapi.com/api.php/provide/vod/"
    )

    /** 本次新增 14 站（cms-direct.json 除 5 个与在册同后端者） */
    private val added = listOf(
        "https://bfzyapi.com/api.php/provide/vod/",
        "https://caiji.maotaizy.cc/api.php/provide/vod/",
        "https://suoniapi.com/api.php/provide/vod/",
        "https://api.zuidapi.com/api.php/provide/vod/",
        "https://sdzyapi.com/api.php/provide/vod/",
        "https://api.wujinapi.me/api.php/provide/vod/",
        "https://jinyingzy.com/api.php/provide/vod/",
        "https://api.guangsuapi.com/api.php/provide/vod/",
        "https://hongniuzy2.com/api.php/provide/vod/",
        "https://www.huyaapi.com/api.php/provide/vod/from/hym3u8",
        "https://jszyapi.com/api.php/provide/vod/",
        "https://m3u8.apiyhzy.com/api.php/provide/vod/",
        "https://www.mdzyapi.com/api.php/provide/vod/",
        "https://tyyszy.com/api.php/provide/vod/"
    )

    @Test
    fun `名册钉住：14 新 + 5 旧，全 https 且地址不重复`() {
        assertEquals(19, DataInitializer.DEFAULT_SOURCES.size)
        assertEquals(
            (legacy + added).toSet(),
            DataInitializer.DEFAULT_SOURCES.map { it.apiUrl }.toSet()
        )
        DataInitializer.DEFAULT_SOURCES.forEach {
            assertNull("${it.name} 地址不合规", SourceSiteRules.addressRejectReason(it.apiUrl))
            assertTrue("${it.name} 名称不能为空", it.name.isNotBlank())
        }
        val urls = DataInitializer.DEFAULT_SOURCES.map { it.apiUrl.lowercase() }
        assertEquals("地址必须两两不同", urls.size, urls.toSet().size)
        val names = DataInitializer.DEFAULT_SOURCES.map { it.name }
        assertEquals("名称必须两两不同", names.size, names.toSet().size)
    }

    @Test
    fun `老设备只补缺的源，已有的一个不碰`() {
        val missing = DataInitializer.missingSources(legacy)
        assertEquals(14, missing.size)
        assertEquals(added.toSet(), missing.map { it.apiUrl }.toSet())
        assertTrue("补进来的源一律启用", missing.all { it.status == 1 })
        assertEquals("补种角色随名册走：14 条里 3 主 11 备", 3, missing.count { it.role == 0 })
        assertEquals(11, missing.count { it.role == 1 })
    }

    @Test
    fun `名册主备：极速暴风樱花做主，其余 16 站做备`() {
        val main = DataInitializer.DEFAULT_SOURCES.filter { it.role == 0 }
        val backup = DataInitializer.DEFAULT_SOURCES.filter { it.role == 1 }
        assertEquals(3, main.size)
        assertEquals(16, backup.size)
        assertEquals(setOf("极速资源", "暴风资源", "樱花资源"), main.map { it.name }.toSet())
    }

    @Test
    fun `补种幂等：全都在时一个不补`() {
        assertTrue(DataInitializer.missingSources(DataInitializer.DEFAULT_SOURCES.map { it.apiUrl }).isEmpty())
        assertTrue(DataInitializer.missingSources(legacy + added).isEmpty())
    }

    @Test
    fun `用户禁用过的源不复活：判缺按全表地址，不看启停`() {
        // 用户把暴风停用了：行还在表里（status=0），补种只看地址在不在，不该把它重新插一行
        val disabled = added.first()
        val missing = DataInitializer.missingSources(legacy + listOf(disabled))
        assertFalse(missing.any { it.apiUrl == disabled })
        assertEquals(13, missing.size)
    }

    @Test
    fun `地址比对与 SourceSiteRules 同口径：大小写与两侧空白归一`() {
        val messy = legacy + added.dropLast(1) + listOf("  ${added.last().uppercase()}  ")
        assertTrue(DataInitializer.missingSources(messy).isEmpty())
    }
}
