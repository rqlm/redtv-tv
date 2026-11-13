package com.redtv.tv.core.data

import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 暂存拷贝的字节口径：备份是"主库 + WAL"两件套。
 *
 * 只拷主文件会丢掉最近一次 checkpoint 之后的全部写入（进度、线路、甚至恢复时刚改的 device_id）；
 * SHM 只是索引缓存，不能跟着走，它由 SQLite 重新打开时自建。
 */
class RestoreSourceCopyTest {

    @Test
    fun `备份的 WAL 必须一起拷进暂存`() {
        val dir = tempDir("wal")
        val source = File(dir, "redtv-20261025-1200.db")
        val staged = File(dir, "redtv-restore-staging.db")
        val main = ByteArray(64 * 1024) { 1 }
        val wal = ByteArray(4096) { 2 }
        source.writeBytes(main)
        File("${source.path}-wal").writeBytes(wal)

        assertTrue(RestoreSourceCopy.copy(source, staged))

        assertArrayEquals(main, staged.readBytes())
        assertArrayEquals("WAL 尾部不能丢", wal, File("${staged.path}-wal").readBytes())
    }

    @Test
    fun `源没有 WAL 时不能留下上一轮的暂存 WAL`() {
        val dir = tempDir("stale")
        val source = File(dir, "redtv-20261025-1200.db")
        val staged = File(dir, "redtv-restore-staging.db")
        source.writeBytes(ByteArray(1024) { 3 })
        // 上一轮暂存留下的尾帧：不清理就会被 SQLite 接到这一轮的新主库上
        File("${staged.path}-wal").writeBytes(ByteArray(512) { 4 })
        File("${staged.path}-shm").writeBytes(ByteArray(512) { 5 })

        assertTrue(RestoreSourceCopy.copy(source, staged))

        assertFalse("暂存 WAL 必须清掉", File("${staged.path}-wal").exists())
        assertFalse("暂存 SHM 必须清掉", File("${staged.path}-shm").exists())
    }

    @Test
    fun `SHM 不拷，交给 SQLite 自己重建`() {
        val dir = tempDir("shm")
        val source = File(dir, "redtv-20261025-1200.db")
        val staged = File(dir, "redtv-restore-staging.db")
        source.writeBytes(ByteArray(1024) { 6 })
        File("${source.path}-shm").writeBytes(ByteArray(512) { 7 })

        assertTrue(RestoreSourceCopy.copy(source, staged))

        assertFalse("SHM 是缓存，不能跟着主库走", File("${staged.path}-shm").exists())
    }

    @Test
    fun `源文件不见了要返回失败且不留下半份暂存`() {
        val dir = tempDir("missing")
        val source = File(dir, "missing.db")
        val staged = File(dir, "redtv-restore-staging.db")

        assertFalse(RestoreSourceCopy.copy(source, staged))

        assertFalse(staged.exists())
        assertFalse(File("${staged.path}-wal").exists())
        assertFalse(File("${staged.path}-shm").exists())
    }

    private val tempDirs = mutableListOf<File>()

    private fun tempDir(tag: String): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "redtv-restorecopy-$tag-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        tempDirs += dir
        return dir
    }

    @After
    fun cleanUp() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }
}
