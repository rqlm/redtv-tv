package com.redtv.tv.core.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 开机迁移清单的源码守卫。
 *
 * 为什么是源码守卫而不是行为测试：清单里挂的是 `suspend (Context) -> Unit`，JVM 单测没有 Android
 * `Context` 实现；而这条链要防的是"清单与两处接线漂移"——加第 6 条迁移时只改了一侧、或把 reset
 * 接到别的迁移上。这类错误只在源码层面可见，所以照 [com.redtv.tv.core.data.local.BlockedRowsSqlTest]
 * 的写法直接读 `src/main` 下的源文件（从模块根或仓库根跑都能定位）。
 */
class CatalogMigrationsTest {

    private val mainRoot: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 src/main，测试须从模块根或仓库根跑")

    // L4 阶段 C：装配点 ServiceLocator 仍在 app 模块（单测工作目录是 core/data，故 app 在 ../../app）
    private val appRoot: File = listOf(File("../../app/src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 app 的 src/main，测试须从模块根或仓库根跑")

    private fun source(relative: String): String {
        val file = listOf(mainRoot, appRoot)
            .map { File(it, relative) }
            .firstOrNull { it.isFile }
        assertTrue("找不到 $relative，守卫失效", file != null)
        return file!!.readText(Charsets.UTF_8)
    }

    private val catalogSource by lazy { source("java/com/redtv/tv/core/data/CatalogMigrations.kt") }
    private val serviceLocatorSource by lazy { source("java/com/redtv/tv/ServiceLocator.kt") }
    private val libraryBackupSource by lazy { source("java/com/redtv/tv/core/data/LibraryBackup.kt") }

    /** 标签与迁移类的对应关系就是清单语义：顺序即执行顺序 */
    private val migrations = listOf(
        "站点角色" to "SiteRoleMigration",
        "片库合并" to "LibraryDedupMigration",
        "红线清退" to "RedLinePurgeMigration",
        "复查清退" to "ReviewPurgeMigration",
        "分类校正" to "CategoryFixMigration",
        "封面替换" to "CoverFixMigration",
    )

    @Test
    fun `清单恰好六条且标签顺序固定`() {
        // 只数构造调用（Entry("标签"），不数 data class 声明
        val labels = Regex("Entry\\(\"([^\"]+)\"").findAll(catalogSource)
            .map { it.groupValues[1] }.toList()
        assertEquals("清单条数变了：加/删迁移必须在这里同步", 6, labels.size)
        assertEquals(
            "执行顺序有业务含义（站点角色必须排在片库合并之前）",
            migrations.map { it.first },
            labels,
        )
    }

    @Test
    fun `每条 run 与 reset 同源`() {
        val runs = Regex("(\\w+)::runIfNeeded").findAll(catalogSource)
            .map { it.groupValues[1] }.toList()
        val resets = Regex("(\\w+)::resetMarker").findAll(catalogSource)
            .map { it.groupValues[1] }.toList()
        assertEquals("run 侧应恰好六条", 6, runs.size)
        assertEquals("reset 侧应恰好六条", 6, resets.size)
        assertEquals(
            "run 与 reset 必须来自同一批迁移：把 reset 接到别的迁移上会漏抹/错抹 marker",
            runs,
            resets,
        )
        assertEquals("清单顺序漂移", migrations.map { it.second }, runs)
        // 标签与类名必须落在同一条 Entry 上：否则日志会把人指到错误的迁移上
        migrations.forEach { (label, cls) ->
            assertTrue(
                "$label 那条 Entry 的 run/reset 没有同时接到 $cls",
                Regex("Entry\\(\"$label\",\\s*$cls::runIfNeeded,\\s*$cls::resetMarker\\)")
                    .containsMatchIn(catalogSource),
            )
        }
    }

    @Test
    fun `ServiceLocator 只遍历清单不再直接调用`() {
        assertTrue(
            "ServiceLocator 必须遍历 CatalogMigrations.ALL",
            serviceLocatorSource.contains("CatalogMigrations.ALL.forEach"),
        )
        migrations.forEach { (_, cls) ->
            assertFalse(
                "$cls.runIfNeeded 还在被直接调用：加第 6 条迁移会漏改这里",
                serviceLocatorSource.contains("$cls.runIfNeeded"),
            )
            assertFalse(
                "$cls 的 import 还在：清单是唯一入口",
                serviceLocatorSource.contains("import com.redtv.tv.core.data.$cls"),
            )
        }
    }

    @Test
    fun `LibraryBackup 只遍历清单抹 marker 且日志由条数派生`() {
        assertTrue(
            "LibraryBackup 必须遍历 CatalogMigrations.ALL 抹 marker",
            libraryBackupSource.contains("CatalogMigrations.ALL.forEach"),
        )
        migrations.forEach { (_, cls) ->
            assertFalse(
                "$cls.resetMarker 还在被直接调用：加第 6 条迁移会漏抹 marker",
                libraryBackupSource.contains("$cls.resetMarker"),
            )
        }
        assertTrue(
            "恢复日志必须由清单长度派生",
            libraryBackupSource.contains("\${CatalogMigrations.ALL.size} 条开机迁移待重跑"),
        )
        assertFalse(
            "LibraryBackup 不许再写死条数",
            libraryBackupSource.contains("五条开机迁移"),
        )
    }

    @Test
    fun `app 主源码里不再有写死的五条开机迁移`() {
        val offenders = mainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText(Charsets.UTF_8).contains("五条开机迁移") }
            .map { it.relativeTo(mainRoot).path }
            .toList()
        assertTrue("这些文件还写着「五条开机迁移」：$offenders", offenders.isEmpty())
    }
}
