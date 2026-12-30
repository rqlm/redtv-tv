package com.redtv.tv.trainer

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 取库（spec §6.2/§6.3/§6.4）：验真口径 + 行读取 + 设备优先合并 */
class LibrarySourceTest {

    private fun tmpDb(name: String): File =
        File(System.getProperty("java.io.tmpdir"), "redtv-libsrc-$name-${System.nanoTime()}.db")

    private fun fixture(name: String): File {
        val f = tmpDb(name)
        LibrarySource.connect(f).use { conn ->
            SqliteFixture.create(conn)
            SqliteFixture.insertSite(conn, 1L, "极速")
            SqliteFixture.insertVideo(conn, 10L, "留下的那部", "2020")
            SqliteFixture.insertVideo(conn, 11L, "已下架的", "2019", deleted = 1, status = 0)
            SqliteFixture.insertVideo(conn, 12L, "被拦停的", "2021", status = 0)
            SqliteFixture.insertLine(conn, 10L, "线路一", 1)
            SqliteFixture.insertLine(conn, 10L, "线路一", 2)
            SqliteFixture.insertLine(conn, 10L, "线路二", 1)
            SqliteFixture.insertLine(conn, 10L, "死线", 1, deleted = 1)
        }
        return f
    }

    @Test
    fun `integrity_check 不 ok 就拒绝`() {
        val f = tmpDb("broken")
        f.writeBytes(ByteArray(4096) { (it % 251).toByte() })
        val e = runCatching { LibrarySource.verifyAndCount(f) }.exceptionOrNull()
        assertTrue(e != null)
    }

    @Test
    fun `可读但页损坏的库也要拒绝`() {
        val f = tmpDb("badpage")
        LibrarySource.connect(f).use { conn ->
            conn.createStatement().use { it.executeUpdate("PRAGMA page_size = 4096") }
            SqliteFixture.create(conn)
            SqliteFixture.insertVideo(conn, 10L, "留下的那部", "2020")
            conn.createStatement().use { s ->
                // 单独一张表放在最后：损坏它的页不影响 tb_video 的查询
                s.executeUpdate("CREATE TABLE tb_pad (x BLOB)")
                s.executeUpdate("INSERT INTO tb_pad VALUES (randomblob(8000))")
            }
        }
        val (pageSize, pageCount) = LibrarySource.connect(f).use { c ->
            c.createStatement().use { s ->
                val ps = s.executeQuery("PRAGMA page_size").use { rs -> rs.next(); rs.getInt(1) }
                val pc = s.executeQuery("PRAGMA page_count").use { rs -> rs.next(); rs.getInt(1) }
                ps to pc
            }
        }
        val readable = LibrarySource.connect(f).use { c ->
            c.createStatement().use { s ->
                s.executeQuery("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1").use { rs ->
                    rs.next(); rs.getInt(1)
                }
            }
        }
        assertEquals("活条目本身还查得动，坏的是别的页", 1, readable)
        RandomAccessFile(f, "rw").use { raf ->
            raf.seek((pageCount - 1).toLong() * pageSize)
            raf.write(ByteArray(pageSize) { 0xFF.toByte() })
        }
        val e = runCatching { LibrarySource.verifyAndCount(f) }.exceptionOrNull()
        assertTrue("页损坏的库必须被 integrity_check 拦下", e != null)
    }

    @Test
    fun `活条目只算 deleted=0 且 status=1`() {
        val f = fixture("live")
        assertEquals(1, LibrarySource.verifyAndCount(f))
        assertEquals(1, LibrarySource.readRows(f).count { r -> r.live })
        assertEquals(3, LibrarySource.readRows(f).size)
    }

    @Test
    fun `空库直接报错`() {
        val f = tmpDb("empty")
        LibrarySource.connect(f).use { conn -> SqliteFixture.create(conn) }
        val e = runCatching { LibrarySource.verifyAndCount(f) }.exceptionOrNull()
        assertTrue("活条目 0 必须拦下", e != null)
    }

    @Test
    fun `行里带上集数线路数与源名`() {
        val row = LibrarySource.readRows(fixture("rows")).first()
        assertEquals("10", row.id)
        assertEquals("留下的那部", row.title)
        assertEquals("2020", row.year)
        assertEquals("极速", row.sourceName)
        assertEquals(2, row.episodeCount)
        assertEquals(2, row.lineCount)
        assertTrue(row.live)
        assertFalse(row.fromDevice)
    }

    @Test
    fun `墓碑行也读出来但标成不活`() {
        val rows = LibrarySource.readRows(fixture("tomb"))
        assertEquals(2, rows.count { !it.live })
    }

    @Test
    fun `合并时设备行覆盖同名 asset 行`() {
        val asset = LibrarySource.readRows(fixture("asset")).map { it.copy(fromDevice = false) }
        val device = LibrarySource.readRows(fixture("device"))
            .map { it.copy(id = "77", fromDevice = true) }
            .filter { it.live }
        val merged = LibrarySource.merge(device, asset)
        val hit = merged.first { it.title == "留下的那部" }
        assertTrue("设备行没顶掉 asset 行", hit.fromDevice && hit.id == "77")
        assertEquals(
            1,
            merged.count { it.title == "留下的那部" }
        )
    }

    @Test
    fun `asset 行 id 一律带 asset 前缀`() {
        val merged = LibrarySource.merge(emptyList(), LibrarySource.readRows(fixture("prefix")))
        assertTrue(merged.all { it.id.startsWith("asset:") })
        assertNotNull(merged.first().numericId)
    }

    @Test
    fun `设备独有的行照单全收`() {
        val asset = LibrarySource.readRows(fixture("a2")).filter { !it.live }
        val device = listOf(
            VideoRow("900", "设备自采新片", "2026", "电视剧", "国产剧", "量子", "简介",
                12, 4, 0L, true, true)
        )
        val merged = LibrarySource.merge(device, asset)
        assertEquals(1, merged.count { it.title == "设备自采新片" })
        assertTrue(merged.first { it.title == "设备自采新片" }.fromDevice)
    }

    @Test
    fun `年份非法的行按无年份参与折叠`() {
        val f = tmpDb("badyear")
        LibrarySource.connect(f).use { conn ->
            SqliteFixture.create(conn)
            SqliteFixture.insertVideo(conn, 5L, "年份乱的", "2020年度")
        }
        val row = LibrarySource.readRows(f).first()
        assertEquals(null, row.year)
        assertEquals(mergeKey("年份乱的", null), row.key)
    }

    @Test
    fun `LAN 序列号的冒号不许进临时目录名`() {
        val name = LibrarySource.dirName("10.10.1.188:5555", 1793084465102L)
        assertEquals("10.10.1.188_5555-1793084465102", name)
        assertFalse("Windows 目录名里不许有冒号：$name", name.contains(':'))
        assertEquals("emulator-5554-1", LibrarySource.dirName("emulator-5554", 1L))
    }

    @Test
    fun `Windows 文本通道注入的 CR 不许带进库字节`() {
        val payload = ByteArray(4096) { (it % 256).toByte() }
        val b64 = java.util.Base64.getEncoder().encodeToString(payload)
        val corrupted = b64.chunked(76).joinToString("\r\n") + "\r\n"
        assertArrayEquals(
            payload,
            LibrarySource.decodePulledBase64(corrupted.toByteArray(Charsets.US_ASCII))
        )
    }

    @Test fun forbiddenTargetNeverReachesEvenTheStopCommand() {
        val calls = mutableListOf<List<String>>()
        val failure = runCatching {
            LibrarySource.pull("mock", "127.0.0.1:5555", tmpDb("unused"),
                exec = { calls += it; error("unexpected command") },
                execBytes = { calls += it; error("unexpected command") })
        }
        assertTrue(failure.isFailure)
        assertTrue(calls.isEmpty())
    }

    @Test fun disconnectAtWalListingCannotBeTreatedAsNoWal() {
        val calls = mutableListOf<List<String>>()
        val out = java.nio.file.Files.createTempDirectory("review-pull").toFile()
        val data = fixture("disconnected")
        try {
            val result = runCatching {
                LibrarySource.pull("mock", "unit-test", out,
                    exec = { cmd ->
                        calls += cmd
                        LibrarySource.Exec(if ("ls" in cmd) 1 else 0, "", "")
                    },
                    execBytes = { cmd ->
                        calls += cmd
                        0 to java.util.Base64.getEncoder().encode(data.readBytes())
                    })
            }
            assertTrue(result.isFailure)
            assertEquals(3, calls.size)
            assertTrue(calls.all { it.take(3) == listOf("mock", "-s", "unit-test") })
            assertTrue("force-stop" in calls.first())
            assertTrue("ls" in calls.last())
        } finally {
            data.delete()
            out.deleteRecursively()
        }
    }
}
