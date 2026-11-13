package com.redtv.tv.core.data

import com.redtv.tv.core.data.local.SourceSiteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 站点角色表的自校验：16 条备源地址是手抄进代码的，抄错/漏抄一条 =
 * 某个主源没让位（或多让位一条独立源），开机静默错标且没有任何报错。
 */
class SiteRoleMigrationTest {

    @Test
    fun `备源清单 16 条且地址两两不同`() {
        assertEquals(16, SiteRoleMigration.BACKUP_URLS.size)
        val urls = SiteRoleMigration.BACKUP_URLS.map { it.lowercase() }
        assertEquals(urls.size, urls.toSet().size)
    }

    @Test
    fun `备源清单与名册的备源集合一致，主源三站不在其中`() {
        val rosterBackups = DataInitializer.DEFAULT_SOURCES.filter { it.role == 1 }.map { it.apiUrl }
        assertEquals(rosterBackups.toSet(), SiteRoleMigration.BACKUP_URLS.toSet())
        val mainUrls = DataInitializer.DEFAULT_SOURCES.filter { it.role == 0 }.map { it.apiUrl }
        assertTrue("主源必须不在备源清单里", mainUrls.none { it in SiteRoleMigration.BACKUP_URLS })
    }

    @Test
    fun `选行逻辑：归一命中才标，已标行与自建源不动`() {
        val rows = listOf(
            SourceSiteEntity(id = 1, name = "百度", apiUrl = "https://api.apibdzy.com/api.php/provide/vod/"),
            SourceSiteEntity(id = 2, name = "火狐", apiUrl = "  HTTPS://HHZYAPI.COM/api.php/provide/vod/  "),
            SourceSiteEntity(id = 3, name = "闪电", apiUrl = "https://sdzyapi.com/api.php/provide/vod/", role = 1),
            SourceSiteEntity(id = 4, name = "自建", apiUrl = "https://example.com/api.php/provide/vod/"),
            SourceSiteEntity(id = 5, name = "极速", apiUrl = "https://jszyapi.com/api.php/provide/vod/")
        )
        assertEquals(listOf(1L, 2L), SiteRoleMigration.selectBackupIds(rows))
    }

    @Test
    fun `选行逻辑：名册原样落库（补种后）选出空集，重跑幂等`() {
        val rows = DataInitializer.DEFAULT_SOURCES.mapIndexed { i, s -> s.copy(id = i + 1L) }
        assertTrue(SiteRoleMigration.selectBackupIds(rows).isEmpty())
    }
}
