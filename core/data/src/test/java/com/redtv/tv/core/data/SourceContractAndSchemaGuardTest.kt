package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P3-5：扩源契约与 schema 版本一致性守卫（EX-01 / EX-02）。
 *
 * EX-01：新增源站的常见漏改是"名册加了、地址不合规"。这里对 BuiltinSources 的每一条
 * 内置源断言其 apiUrl 通过 SourceSiteRules.addressRejectReason（返回 null 才算合规），
 * 并守住名册非空、名称与地址不重复。
 *
 * EX-02：Room 的 schemas/ 目录最大版本必须等于 AppDatabase.version。漏改任一处，
 * 老设备开库会当场崩，故用源码扫描把这条一致性钉住。
 */
class SourceContractAndSchemaGuardTest {

    @Test
    fun `每个内置源的地址都合规`() {
        assertTrue("内置源名册为空，守卫失效", BuiltinSources.BUILTIN_SOURCES.isNotEmpty())
        val bad = BuiltinSources.BUILTIN_SOURCES.filter { src ->
            SourceSiteRules.addressRejectReason(src.apiUrl) != null
        }.map { "${it.name}:${it.apiUrl}" }
        assertTrue("这些内置源的地址不合规（应全部 https 且格式正确）：$bad", bad.isEmpty())
    }

    @Test
    fun `内置源名称与地址不重复`() {
        val sources = BuiltinSources.BUILTIN_SOURCES
        val dupNames = sources.groupBy { it.name }.filterValues { it.size > 1 }.keys
        assertTrue("内置源存在重复名称：$dupNames", dupNames.isEmpty())
        val dupUrls = sources.groupBy { it.apiUrl.trim() }.filterValues { it.size > 1 }.keys
        assertTrue("内置源存在重复地址：$dupUrls", dupUrls.isEmpty())
    }

    @Test
    fun `schemas 目录最大版本等于 AppDatabase 版本`() {
        val schemasDir = locateSchemasDir()
        assertTrue("找不到 schemas 目录：${schemasDir.absolutePath}", schemasDir.isDirectory)
        val schemaVersions = schemasDir.listFiles()
            ?.mapNotNull { it.name }
            ?.filter { it.endsWith(".json") }
            ?.mapNotNull { it.substringBefore(".json").toIntOrNull() }
            ?: emptyList()
        assertTrue("schemas 目录没有任何版本 JSON：${schemasDir.absolutePath}", schemaVersions.isNotEmpty())
        val maxSchema = schemaVersions.max()

        val dbVersion = readAppDatabaseVersion()
        assertNotEquals("读不到 AppDatabase.version，守卫失效", -1, dbVersion)
        assertEquals("schemas/ 最大版本($maxSchema) 与 AppDatabase.version($dbVersion) 不一致", maxSchema, dbVersion)
    }

    private fun locateSchemasDir(): File {
        val candidates = listOf(
            File("schemas/com.redtv.tv.core.data.local.AppDatabase"),
            File("core/data/schemas/com.redtv.tv.core.data.local.AppDatabase"),
        )
        return candidates.firstOrNull { it.isDirectory } ?: candidates[0]
    }

    private fun readAppDatabaseVersion(): Int {
        val candidates = listOf(
            File("src/main/java/com/redtv/tv/core/data/local/AppDatabase.kt"),
            File("core/data/src/main/java/com/redtv/tv/core/data/local/AppDatabase.kt"),
        )
        val file = candidates.firstOrNull { it.isFile } ?: return -1
        val m = Regex("version\\s*=\\s*(\\d+)").find(file.readText())
        return m?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }
}