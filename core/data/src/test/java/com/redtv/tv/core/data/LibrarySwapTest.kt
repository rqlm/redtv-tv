package com.redtv.tv.core.data

import com.redtv.tv.core.data.LibrarySwap.Result
import java.io.File
import java.io.FileOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 盖库这一步的字节口径。真机上的内容复检要 Context 和 Android SQLite，但"坏暂存件不许盖掉
 * 本机唯一一份片库"这条规则落在 [LibrarySwap] 的编排上：复检、复制、改名、回滚，
 * 全部用临时目录里的真文件钉死。
 *
 * 标记（pending_restore）的保留/清除归调用方 [LibraryBackup.applyPendingRestore]，这里不碰。
 */
class LibrarySwapTest {

    @Test
    fun `复检不通过时一个字节都不动，也不留半截副本`() {
        val (staged, target) = pair("refuse")
        val original = bytes("本机唯一的那份片库")
        target.writeBytes(original)
        staged.writeBytes(bytes("坏掉的暂存件"))

        val result: Result = LibrarySwap.swap(staged, target, recheck = { false })

        assertTrue("复检拒绝必须是 Refused，实际 $result", result is Result.Refused)
        assertArrayEquals("拒绝覆盖后原库必须逐字节不变", original, target.readBytes())
        assertFalse("失败不能留下 .restoring 半成品", restoring(target).exists())
        assertFalse("没有换库就不该出现复原副本", before(target).exists())
    }

    @Test
    fun `复检通过才盖库，原库改名留在盘上`() {
        val (staged, target) = pair("swap")
        val original = bytes("换库前的原库")
        val replacement = bytes("从 U 盘恢复回来的新库")
        target.writeBytes(original)
        staged.writeBytes(replacement)

        val result: Result = LibrarySwap.swap(staged, target, recheck = { true })

        assertEquals(Result.Swapped, result)
        assertArrayEquals("新库必须逐字节落到 target", replacement, target.readBytes())
        assertArrayEquals("原库不是被删掉，而是改名保留", original, before(target).readBytes())
        assertFalse(".restoring 不能残留", restoring(target).exists())
    }

    @Test
    fun `原库改名失败时不覆盖并说得出原因`() {
        val (staged, target) = pair("rename-fail")
        val original = bytes("rename 失败时它必须原样在这儿")
        target.writeBytes(original)
        staged.writeBytes(bytes("暂存件"))
        // 用同名目录占住 before 这个名字：文件 rename 到目录上必然失败（Linux/Windows 一致）
        assertTrue(before(target).mkdirs())

        val result: Result = LibrarySwap.swap(staged, target, recheck = { true })

        assertTrue("换名失败必须报出来，实际 $result", result is Result.Failed)
        assertTrue("失败原因不能是空话", (result as Result.Failed).why.isNotBlank())
        assertArrayEquals("原库一个字节都不能丢", original, target.readBytes())
        assertFalse(".restoring 不能残留", restoring(target).exists())
    }

    @Test
    fun `拷贝期间暂存件变短就拒绝，不能让半份库顶上去`() {
        val (staged, target) = pair("short")
        val original = bytes("原库")
        val full = ByteArray(8192) { (it % 251).toByte() }
        target.writeBytes(original)
        staged.writeBytes(full)

        // 复检读过的那份是完整的；到真正拷贝前它被截短了（拔盘 / 并发重写）。
        // 长度基准必须在复检之前取，才接得住这种"检查完就变"的窗口。
        val result: Result = LibrarySwap.swap(staged, target, recheck = { file ->
            FileOutputStream(file).use { it.write(full, 0, full.size / 2) }
            true
        })

        assertTrue("半份副本不许顶上去，实际 $result", result is Result.Failed)
        assertArrayEquals("拒绝覆盖后原库必须逐字节不变", original, target.readBytes())
        assertFalse(".restoring 不能残留", restoring(target).exists())
    }

    @Test
    fun `复检抛异常按拒绝处理，异常不许穿出去`() {
        val (staged, target) = pair("throw")
        val original = bytes("原库")
        target.writeBytes(original)
        staged.writeBytes(bytes("暂存件"))

        // Android 的 SQLiteDatabase 遇到坏库是开库/查表当场抛，不是返回 false
        val result: Result = LibrarySwap.swap(staged, target, recheck = {
            throw IllegalStateException("开库当场抛")
        })

        assertTrue("异常必须折成 Refused，实际 $result", result is Result.Refused)
        assertArrayEquals(original, target.readBytes())
        assertFalse(".restoring 不能残留", restoring(target).exists())
    }

    @Test
    fun `上次改名后中断，原库能从 before 改回来`() {
        val (_, target) = pair("orphan-recover")
        val original = bytes("两次改名之间被杀时留在 before 的原库")
        before(target).writeBytes(original)

        val recovered = LibrarySwap.recoverOrphanedBefore(target)

        assertTrue("target 缺失且 before 在盘上，必须复原", recovered)
        assertArrayEquals("改回来的必须是原库逐字节", original, target.readBytes())
        assertFalse("复原之后 before 不能还留着", before(target).exists())
    }

    @Test
    fun `target 还在时不做复原`() {
        val (_, target) = pair("orphan-noop")
        val current = bytes("target 还完整活着")
        target.writeBytes(current)
        before(target).writeBytes(bytes("上一次换库留下的退路"))

        val recovered = LibrarySwap.recoverOrphanedBefore(target)

        assertFalse("target 已存在时不许动", recovered)
        assertArrayEquals("target 一个字节都不能变", current, target.readBytes())
        assertTrue("before 也不许顺手删掉", before(target).exists())
    }

    @Test
    fun `before 不存在时什么也不做`() {
        val (_, target) = pair("orphan-none")

        val recovered = LibrarySwap.recoverOrphanedBefore(target)

        assertFalse("没有 before 就没有可复原的东西", recovered)
        assertFalse("不能凭空创建 target", target.exists())
        assertFalse("before 本就不存在", before(target).exists())
    }

    @Test
    fun `换库时旧库的 WAL 和 SHM 必须跟着原库改名走`() {
        val (staged, target) = pair("wal-park")
        val oldWal = bytes("旧库未并回主文件的尾帧")
        val oldShm = bytes("旧库 SHM 索引")
        target.writeBytes(bytes("换库前的原库"))
        File("${target.path}-wal").writeBytes(oldWal)
        File("${target.path}-shm").writeBytes(oldShm)
        staged.writeBytes(bytes("从 U 盘恢复回来的新库"))

        val result: Result = LibrarySwap.swap(staged, target, recheck = { true })

        assertEquals(Result.Swapped, result)
        // SQLite 按文件名关联 WAL，不校验主库身份：旧 sidecar 留在 target 旁边就会被重放到新库
        assertFalse("旧 WAL 不能留在新库旁边", File("${target.path}-wal").exists())
        assertFalse("旧 SHM 不能留在新库旁边", File("${target.path}-shm").exists())
        assertArrayEquals("旧 WAL 要跟着原库一起保留", oldWal, sidecar(before(target), "-wal").readBytes())
        assertArrayEquals("旧 SHM 要跟着原库一起保留", oldShm, sidecar(before(target), "-shm").readBytes())
    }

    @Test
    fun `中断复原时 WAL 要跟着原库一起回来`() {
        val (_, target) = pair("orphan-wal")
        val original = bytes("两次改名之间被杀时留在 before 的原库")
        val oldWal = bytes("原库未并回的尾帧")
        before(target).writeBytes(original)
        sidecar(before(target), "-wal").writeBytes(oldWal)

        val recovered = LibrarySwap.recoverOrphanedBefore(target)

        assertTrue("target 缺失且 before 在盘上，必须复原", recovered)
        assertArrayEquals(original, target.readBytes())
        assertArrayEquals("WAL 必须跟着主库搬回 target", oldWal, sidecar(target, "-wal").readBytes())
        assertFalse("before 侧不能还留着 WAL", sidecar(before(target), "-wal").exists())
    }

    @Test
    fun `target 不存在但残留 WAL 时必须挪走，不能挂到新库上`() {
        val (staged, target) = pair("orphan-sidecar")
        val staleWal = bytes("没有主库的残留 WAL")
        File("${target.path}-wal").writeBytes(staleWal)
        staged.writeBytes(bytes("新库"))

        val result: Result = LibrarySwap.swap(staged, target, recheck = { true })

        assertEquals(Result.Swapped, result)
        assertFalse("残留 WAL 不能留在新库旁边", File("${target.path}-wal").exists())
        assertArrayEquals("残留 WAL 按旧库的一部分保留到 before", staleWal, sidecar(before(target), "-wal").readBytes())
    }

    /**
     * 原库改名失败时，sidecar 必须跟着主库留在原位。
     * 这条在修复前也是绿的（旧代码根本没动 sidecar），它的牙由"删掉回滚逻辑"的变异来证明。
     */
    @Test
    fun `原库改名失败时 WAL 必须跟主库一起留在原位`() {
        val (staged, target) = pair("rename-fail-wal")
        target.writeBytes(bytes("原库"))
        val oldWal = bytes("旧 WAL")
        File("${target.path}-wal").writeBytes(oldWal)
        staged.writeBytes(bytes("暂存件"))
        assertTrue(before(target).mkdirs())

        val result: Result = LibrarySwap.swap(staged, target, recheck = { true })

        assertTrue("换名失败必须报出来，实际 $result", result is Result.Failed)
        assertArrayEquals("WAL 必须跟主库一起留在原位", oldWal, File("${target.path}-wal").readBytes())
        assertFalse("失败后不能把 WAL 留在 before 侧", sidecar(before(target), "-wal").exists())
    }

    private val tempDirs = mutableListOf<File>()

    private fun pair(tag: String): Pair<File, File> {
        val dir = File(System.getProperty("java.io.tmpdir"), "redtv-swap-$tag-${System.nanoTime()}")
        assertTrue(dir.mkdirs())
        tempDirs += dir
        val staged = File(dir, "redtv-restore-staging.db").apply { deleteOnExit() }
        val target = File(dir, "redtv.db").apply { deleteOnExit() }
        // 目标库的父目录必须先存在：真机上是 databases/，由 Room 建好
        return staged to target
    }

    @After
    fun cleanUp() {
        // 用例③会在 before 这个名字上建目录；只靠 deleteOnExit 收不干净，每个用例自己的目录自己删
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }

    private fun restoring(target: File): File = File("${target.path}.restoring")

    private fun before(target: File): File =
        File(target.parentFile, LibrarySwap.BEFORE_NAME)

    private fun sidecar(db: File, suffix: String): File = File("${db.path}$suffix")

    private fun bytes(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)
}
