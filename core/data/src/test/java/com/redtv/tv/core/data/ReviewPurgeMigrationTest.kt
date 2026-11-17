package com.redtv.tv.core.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 复查清退迁移的判据。
 *
 * 前 10 条是真行为测试（parse / sha256 / selectTargets 都是纯函数）；后 5 条是源码守卫——
 * `apply` 要 Room 的 AppDatabase、`runIfNeeded` 要 Android Context 与 Log，JVM 单测都拿不到，
 * 而它们要防的错（换 DAO、改写入顺序、事务没成也写哈希）只在源码层面可见。
 * 读源文件的方式照 [CatalogMigrationsTest]：从模块根或仓库根跑都能定位。
 */
class ReviewPurgeMigrationTest {

    private val appMain: File = listOf(File("src/main"), File("app/src/main"))
        .firstOrNull { it.isDirectory }
        ?: error("找不到 app 的 src/main，测试须从模块根或仓库根跑")

    private val trainerMain: File = listOf(
        // 单测工作目录是 core/data，trainer 在仓库根的 tools/ 下
        File("../../tools/trainer/src/main"),
        File("tools/trainer/src/main")
    ).firstOrNull { it.isDirectory } ?: error("找不到 trainer 的 src/main")

    private fun migrationSource(): String =
        File(appMain, "java/com/redtv/tv/core/data/ReviewPurgeMigration.kt").readText(Charsets.UTF_8)

    private fun daosSource(): String =
        File(appMain, "java/com/redtv/tv/core/data/local/VideoDao.kt").readText(Charsets.UTF_8)

    private fun purgeTableSource(): String =
        File(trainerMain, "kotlin/com/redtv/tv/trainer/ReviewPurgeTable.kt").readText(Charsets.UTF_8)

    private val ok = ReviewPurgeMigration.PurgeRow("战火中的青春", "2021")

    @Test
    fun `两列正常行解析并保留原样题名`() {
        val rows = ReviewPurgeMigration.parse("# title\tyear\n战火中的青春\t2021\n")
        assertEquals(listOf(ok), rows)
    }

    @Test
    fun `空年份读成 null 而不是空串`() {
        // SQL 侧用的是 `year IS :year`：空串永远匹配不上 NULL 列，读成 null 才退得了无年份的行
        val rows = ReviewPurgeMigration.parse("# title\tyear\n无年份的片子\t\n")
        assertEquals(1, rows.size)
        assertEquals(null, rows.first().year)
    }

    @Test
    fun `注释行与空行跳过`() {
        val rows = ReviewPurgeMigration.parse("# title\tyear\n\n# 补一句说明\n白发魔女\t1995\n\n")
        assertEquals(listOf(ReviewPurgeMigration.PurgeRow("白发魔女", "1995")), rows)
    }

    @Test
    fun `列数不对的坏行带行号当场抛`() {
        val e = runCatching {
            ReviewPurgeMigration.parse("# title\tyear\n甲\t2020\n乙\t2021\t多出来一列\n")
        }.exceptionOrNull()
        assertTrue("坏行必须抛 IllegalArgumentException，实际 [$e]", e is IllegalArgumentException)
        // 行号按文件实际行号算（表头是第 1 行，坏行是第 3 行）
        assertTrue("报错要指出行号，实际：[${e?.message}]", e!!.message!!.contains("第 3 行"))
    }

    @Test
    fun `题名归一后为空的行拒绝`() {
        // 这种行退不了任何片子，留在表里只会让"表内 N 条"虚高，未命中数也跟着虚高
        val e = runCatching { ReviewPurgeMigration.parse("# title\tyear\n《》\t2020\n") }.exceptionOrNull()
        assertTrue("应当拒绝，实际 [$e]", e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("归一后为空"))
    }

    @Test
    fun `重复键折叠只留一条`() {
        val rows = ReviewPurgeMigration.parse(
            "# title\tyear\n甲\t2020\n甲\t2020\n甲\t2021\n"
        )
        assertEquals("同名同年折成一条、换年份算另一条", 2, rows.size)
    }

    @Test
    fun `CRLF 行尾不影响解析`() {
        val rows = ReviewPurgeMigration.parse("# title\tyear\r\n甲\t2020\r\n")
        assertEquals(listOf(ReviewPurgeMigration.PurgeRow("甲", "2020")), rows)
    }

    @Test
    fun `sha256 与已知向量一致`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ReviewPurgeMigration.sha256("abc".toByteArray(Charsets.UTF_8))
        )
    }

    @Test
    fun `篡改一个字节哈希就变——负向对照：改过的表必须重放`() {
        val a = ReviewPurgeMigration.sha256("# title\tyear\n甲\t2020\n".toByteArray(Charsets.UTF_8))
        val b = ReviewPurgeMigration.sha256("# title\tyear\n甲\t2021\n".toByteArray(Charsets.UTF_8))
        assertNotEquals(a, b)
    }

    @Test
    fun `未命中行算未命中而不是跳过`() {
        val rows = listOf(ok, ReviewPurgeMigration.PurgeRow("库里根本没有的片", "2030"))
        val targets = ReviewPurgeMigration.selectTargets(rows) { row ->
            if (row == ok) listOf(12L) else emptyList()
        }
        assertEquals("表内两条都要出结果", 2, targets.size)
        assertTrue(targets[0].hit)
        assertFalse(targets[1].hit)
        assertEquals(
            "命中/未命中计数必须由同一份结果派生",
            1,
            targets.count { it.hit }
        )
        assertEquals(1, targets.size - targets.count { it.hit })
    }

    @Test
    fun `命中判据仍是标题加年份的活行查询`() {
        // 整张表幂等重放全靠这条 SQL：已经是墓碑（deleted=1）或被拦停（status=0）的行不会被第二次改
        assertTrue(
            "getActiveIdsByTitleYear 的判据变了，必须回来核对重放语义",
            daosSource().contains("WHERE title = :title AND year IS :year AND deleted = 0 AND status = 1")
        )
    }

    @Test
    fun `apply 用同一个 now 软删线路并打墓碑，循环后清观看痕迹`() {
        val s = migrationSource()
        assertTrue("线路软删要带 now", s.contains("softDeleteAllForVideo(id, now)"))
        assertTrue("墓碑要带同一个 now", s.contains("markTombstone(id, now)"))
        assertTrue(
            "痕迹清理必须排在整表之后（本轮新退的也要收）",
            // 用最后一次出现：apply 的 KDoc 里也引用了这句，注释不该参与顺序判据
            s.lastIndexOf("deleteProgressOfPurged()") > s.indexOf("markTombstone(id, now)")
        )
        assertTrue("now 只能在事务里取一次", Regex("val now = System.currentTimeMillis()").containsMatchIn(s))
    }

    @Test
    fun `apply 不许复活任何条目`() {
        // 派生表是"只减不加"的指令：条目从表里消失（改判 keep）不等于片子回活，回活走人工恢复流程
        val s = migrationSource()
        listOf("restoreFromTombstone", "getTombstonesByTitleYear", "deleted = 0, status = 1").forEach {
            assertFalse("迁移里出现了复活用的 [$it]", s.contains(it))
        }
    }

    @Test
    fun `哈希只在事务成功之后写回`() {
        val s = migrationSource()
        val put = s.indexOf("putString(KEY_APPLIED, current)")
        assertTrue("没写哈希：下次开机整表重放", put > 0)
        val apply = s.indexOf("apply(AppDatabase.getDatabase(context), rows)")
        assertTrue("哈希写在了事务之前：失败一次就永久漏账", put > apply)
        assertTrue(
            "解析失败与读表失败都不许写哈希（两处 return 在 putString 之前）",
            s.indexOf("整表不应用") < put && s.indexOf("本轮无可应用清退") < put
        )
    }

    @Test
    fun `app 侧表名与 trainer 侧派生路径指向同一个文件`() {
        // 两侧各写一次字面量是硬约束（app 编不进 trainer），漂了就变成"电脑写一张、盒子读另一张"
        val assetName = Regex("const val ASSET_NAME = \"([^\"]+)\"")
            .find(migrationSource())!!.groupValues[1]
        val tablePath = Regex("const val PATH = \"([^\"]+)\"")
            .find(purgeTableSource())!!.groupValues[1]
        assertTrue(
            "派生表路径 [$tablePath] 的文件名不是 [$assetName]",
            tablePath.substringAfterLast('/') == assetName
        )
    }
}
