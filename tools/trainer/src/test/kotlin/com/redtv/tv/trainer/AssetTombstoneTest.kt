package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** asset 库打墓碑（spec §7.1/§9.2）：改名式删除的唯一入口，宁可拒绝也不许猜 */
class AssetTombstoneTest {

    /** 每条用例一个私有目录：断言"没留下残骸"必须只看自己那块地方 */
    private class Harness(name: String) {
        val dir = File(System.getProperty("java.io.tmpdir"), "redtv-tomb-$name-${System.nanoTime()}").apply { mkdirs() }
        val db = File(dir, "redtv.db")
        val backup = File(dir, "backup")
        init {
            LibrarySource.connect(db).use { conn ->
                SqliteFixture.create(conn)
                SqliteFixture.insertVideo(conn, 10L, "留下的那部", "2020")
                SqliteFixture.insertVideo(conn, 11L, "要清的", "2019")
                SqliteFixture.insertVideo(conn, 12L, "要清的", "2020")
                SqliteFixture.insertVideo(conn, 13L, "重名的", "2021")
                SqliteFixture.insertVideo(conn, 14L, "重名的", "2021")
                SqliteFixture.insertVideo(conn, 15L, "已经是墓碑", "2020", deleted = 1, status = 0)
                SqliteFixture.insertLine(conn, 11L, "线路一", 1)
                SqliteFixture.insertLine(conn, 12L, "线路一", 1)
                SqliteFixture.insertLine(conn, 12L, "线路一", 2)
                SqliteFixture.insertProgress(conn, 12L)
                SqliteFixture.insertProgress(conn, 13L)
            }
        }
        fun live(): List<VideoRow> = LibrarySource.readRows(db).filter { it.live }
        fun count(sql: String): Int = LibrarySource.connect(db).use { c ->
            c.createStatement().use { s ->
                s.executeQuery(sql).let { rs -> rs.next(); rs.getInt(1) }
            }
        }
    }

    @Test
    fun `同名不同年只点中年那一条`() {
        val h = Harness("year")
        val choice = AssetTombstone.choose(h.live(), "要清的", "2019")
        assertTrue(choice is TombstoneChoice.Single)
        assertEquals(11L, (choice as TombstoneChoice.Single).id)
    }

    @Test
    fun `同名同年两行拒绝而不是挑一条`() {
        val h = Harness("dup")
        val choice = AssetTombstone.choose(h.live(), "重名的", "2021")
        assertTrue("两行必须报歧义，实际：$choice", choice is TombstoneChoice.Ambiguous)
        assertEquals(2, (choice as TombstoneChoice.Ambiguous).rows.size)
    }

    @Test
    fun `归一后同名视为同名`() {
        val h = Harness("norm")
        val choice = AssetTombstone.choose(h.live(), "《要清的》", "2019")
        assertTrue(choice is TombstoneChoice.Single)
    }

    @Test
    fun `库里没有这一部`() {
        val h = Harness("none")
        assertTrue(AssetTombstone.choose(h.live(), "查无此片", "2020") is TombstoneChoice.None)
    }

    @Test
    fun `墓碑行不算库里没有也不算命中`() {
        val h = Harness("already")
        assertTrue(AssetTombstone.choose(h.live(), "已经是墓碑", "2020") is TombstoneChoice.None)
    }

    @Test
    fun `打墓碑同时软删线路并口径一致`() {
        val h = Harness("apply")
        LibrarySource.connect(h.db).use { conn ->
            val applied = AssetTombstone.tombstone(conn, listOf(12L), 999L)
            assertEquals(2, applied.linesDropped)
            assertEquals(1, applied.videosTombstoned)
        }
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_video WHERE id=12 AND deleted=0"))
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_video WHERE id=12 AND status=1"))
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_play_line WHERE video_id=12 AND deleted=0"))
    }

    @Test
    fun `清退即清观看痕迹含其它墓碑行`() {
        val h = Harness("progress")
        LibrarySource.connect(h.db).use { AssetTombstone.tombstone(it, listOf(12L), 999L) }
        // 13L 是另一条同名歧义行没被动；12L 清了；痕迹口径是「所有 deleted=1 或 status=0」
        assertEquals(0, h.count("SELECT COUNT(*) FROM tb_watch_progress WHERE video_id=12"))
        assertTrue(h.count("SELECT COUNT(*) FROM tb_watch_progress WHERE video_id=13") >= 1)
    }

    @Test
    fun `purge 走完整链备份与工作副本都不留残骸`() {
        val h = Harness("purge")
        val before = h.count("SELECT COUNT(*) FROM tb_video WHERE deleted=0 AND status=1")
        val out = AssetTombstone.purge(h.db, h.backup, TitleYearPair("要清的", "2019"), 999L)
        assertTrue("清退失败：$out", out is TombstoneOutcome.Purged)
        assertEquals(before - 1, h.count("SELECT COUNT(*) FROM tb_video WHERE deleted=0 AND status=1"))
        val backups = h.backup.listFiles()?.toList() ?: emptyList()
        assertEquals(1, backups.size)
        assertFalse("工作副本没清干净", File(h.db.parentFile, "redtv.db.review-work").exists())
        assertFalse(File(h.db.parentFile, "redtv.db.review-work-wal").exists())
        assertFalse("临时件残骸留在 asset 目录", h.db.parentFile.list()!!.any { it.endsWith(".tmp") })
        // 备份必须还能读，且读出来的活条目数是被改之前的数
        assertEquals(before, LibrarySource.verifyAndCount(backups.first()))
    }

    @Test
    fun `purge 遇到歧义拒绝并且不动库`() {
        val h = Harness("refuse")
        val md5 = ReviewIo.sha256Hex(h.db.readBytes())
        val out = AssetTombstone.purge(h.db, h.backup, TitleYearPair("重名的", "2021"), 999L)
        assertTrue("歧义必须拒绝：$out", out is TombstoneOutcome.Refused)
        assertTrue((out as TombstoneOutcome.Refused).reason.contains("歧义"))
        assertEquals("拒绝之后库不该被动", md5, ReviewIo.sha256Hex(h.db.readBytes()))
    }

    @Test
    fun `purge 失败也要把工作副本清走`() {
        val h = Harness("failclean")
        LibrarySource.connect(h.db).use { conn ->
            conn.createStatement().use { it.executeUpdate("UPDATE tb_video SET deleted = 1, status = 0") }
        }
        val e = runCatching {
            AssetTombstone.purge(h.db, h.backup, TitleYearPair("留下的那部", "2020"), 999L)
        }.exceptionOrNull()
        assertTrue("活条目 0 必须抛", e != null)
        assertFalse("失败路径的工作副本没清走", File(h.db.parentFile, "redtv.db.review-work").exists())
        assertFalse(File(h.db.parentFile, "redtv.db.review-work-wal").exists())
        assertFalse(File(h.db.parentFile, "redtv.db.review-work-shm").exists())
    }

    @Test
    fun `purge 找不到条目也拒绝`() {
        val h = Harness("miss")
        val out = AssetTombstone.purge(h.db, h.backup, TitleYearPair("查无此片", "2020"), 999L)
        assertTrue(out is TombstoneOutcome.NotLive)
    }
}
