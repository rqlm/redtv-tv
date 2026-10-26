package com.redtv.tv.core.data

import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导出与暂存共用的落盘口径：写完、flush、sync，再量长度。
 *
 * 这台机器要防的就是拔 U 盘/断电；字节还在页缓存里，等于没复制。
 * `fd.sync()` 在 JVM 里观察不到，所以把落盘动作做成注入口，钉住两件事：
 * 它确实被调用，而且调用时源文件的全部字节已经写完。
 */
class DurableCopyTest {

    @Test
    fun `拷贝内容逐字节一致`() {
        val dir = tempDir("bytes")
        val source = File(dir, "source.db")
        val target = File(dir, "target.db")
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        source.writeBytes(bytes)

        DurableCopy.copy(source, target)

        assertArrayEquals(bytes, target.readBytes())
        assertEquals(source.length(), target.length())
    }

    @Test
    fun `落盘回调在整份写完并 flush 之后才调用`() {
        val dir = tempDir("sync")
        val source = File(dir, "source.db")
        val target = File(dir, "target.db")
        source.writeBytes(ByteArray(200_000) { (it % 197).toByte() })

        var syncedAt = -1L
        var syncCalls = 0
        DurableCopy.copy(source, target) {
            syncCalls += 1
            syncedAt = target.length()
        }

        assertEquals("sync 只能调一次", 1, syncCalls)
        assertEquals("sync 之前必须把源文件全部写完", source.length(), syncedAt)
        assertEquals(source.length(), target.length())
    }

    @Test
    fun `源文件不存在时不能留下半份目标`() {
        val dir = tempDir("missing")
        val source = File(dir, "missing.db")
        val target = File(dir, "target.db")

        val failure = runCatching { DurableCopy.copy(source, target) }

        assertTrue("源文件不存在必须抛错", failure.isFailure)
        assertFalse("失败不能留下半份目标文件", target.exists())
    }

    private val tempDirs = mutableListOf<File>()

    private fun tempDir(tag: String): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "redtv-durable-$tag-${System.nanoTime()}")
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
