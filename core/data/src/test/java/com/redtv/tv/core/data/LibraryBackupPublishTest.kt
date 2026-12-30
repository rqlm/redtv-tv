package com.redtv.tv.core.data

import com.redtv.tv.core.data.LibraryBackupGate.RestoreVerdict
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryBackupPublishTest {
    @get:Rule val temp = TemporaryFolder()
    private val dir by lazy { temp.newFolder("usb") }
    private val source by lazy { temp.newFile("source.db") }

    private fun publish(
        value: Int,
        verify: (File) -> RestoreVerdict = { checkIntegrity(it) },
        // Windows 的 File.renameTo 不支持替换。显式模拟 Android 同目录改名覆盖占位文件的语义。
        rename: (File, File) -> Boolean = { from, to ->
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        }
    ): File {
        DriverManager.getConnection("jdbc:sqlite:" + source.path).use { db ->
            db.createStatement().use {
                it.execute("CREATE TABLE IF NOT EXISTS sample(id INTEGER PRIMARY KEY)")
                it.execute("INSERT INTO sample VALUES ($value)")
            }
        }
        val stamp = LibraryBackupPublisher.publish(source, dir, "20261230-120103", verify, rename)
        return File(dir, LibraryBackupGate.fileName(stamp))
    }

    private fun checkIntegrity(file: File): RestoreVerdict {
        assertTrue(file.isFile)
        DriverManager.getConnection("jdbc:sqlite:" + file.path).use { db ->
            db.createStatement().use { statement ->
                statement.executeQuery("PRAGMA integrity_check").use {
                    assertTrue(it.next())
                    assertEquals("ok", it.getString(1))
                }
            }
        }
        return RestoreVerdict.OK
    }

    private fun listed() = dir.listFiles()!!.filter { LibraryBackupGate.stampOf(it.name) != null }.toSet()

    @Test fun twoExportsInOneSecondStayReadableAndDistinct() {
        val first = publish(1)
        val bytes = first.readBytes()
        val second = publish(2)
        assertNotEquals(first, second)
        assertEquals(setOf(first, second), listed())
        assertArrayEquals(bytes, first.readBytes())
        checkIntegrity(first)
        checkIntegrity(second)
        assertTrue(second.name > first.name)
        assertEquals("2026-12-30 12:01:03", LibraryBackupGate.readableStamp("20261230-120103-0001"))
        assertEquals("2026-12-30 12:01:03 · 第2份", LibraryBackupGate.readableStamp("20261230-120103-0002"))
    }

    @Test fun renameFailurePreservesFirstBackup() {
        val first = publish(1)
        val bytes = first.readBytes()
        val error = runCatching { publish(2, rename = { _, _ -> false }) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(setOf(first), listed())
        assertArrayEquals(bytes, first.readBytes())
        checkIntegrity(first)
    }

    @Test fun rejectedBytesNeverAcquireAListedName() {
        val first = publish(1)
        val bytes = first.readBytes()
        var visibleDuringCheck: Set<File>? = null
        val error = runCatching {
            publish(2, verify = {
                visibleDuringCheck = listed()
                RestoreVerdict.CORRUPT
            })
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(setOf(first), visibleDuringCheck)
        assertEquals(setOf(first), listed())
        assertArrayEquals(bytes, first.readBytes())
        checkIntegrity(first)
        assertTrue(dir.listFiles()!!.any { it.name.endsWith(".rejected") })
    }

    @Test fun externalCollisionDuringCheckCannotClobberExistingFiles() {
        val legacy = File(dir, "redtv-20261230-1201.db").apply { writeText("legacy") }
        val wal = File(dir, "redtv-20261230-120103-0001.db-wal").apply { writeText("wal") }
        val race = File(dir, "redtv-20261230-120103-0002.db")
        val result = runCatching {
            publish(1, verify = {
                race.writeText("external")
                checkIntegrity(it)
            })
        }
        assertEquals("legacy", legacy.readText())
        assertEquals("wal", wal.readText())
        assertEquals("external", race.readText())
        assertTrue(result.isFailure || result.getOrThrow().name == "redtv-20261230-120103-0003.db")
    }
}
