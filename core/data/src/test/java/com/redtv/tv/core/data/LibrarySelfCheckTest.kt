package com.redtv.tv.core.data

import com.redtv.tv.core.data.LibrarySelfCheck.Verdict
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 开机体检的判断口径。这里钉的全是"动错一下就再也回不来"的分支：
 * 真读写要 Context 和库文件（JVM 单测碰不到），但要不要挪走一份库的判断、以及那份字节到底怎么个复制法
 * 都是纯函数，必须逐条锁死。
 */
class LibrarySelfCheckTest {

    @Test
    fun `还没有库文件时不做任何判定`() {
        assertEquals(
            Verdict.NO_FILE,
            LibrarySelfCheck.verdict(
                filePresent = false,
                sqliteHeaderOk = false,
                integrityOk = false,
                progressReadable = false,
                progressRows = LibrarySelfCheck.ROWS_UNKNOWN
            )
        )
    }

    @Test
    fun `魔数对不上就不是 SQLite 文件 挪走换一份预置库`() {
        // 拷到一半断的、被人当别的文件盖过来的——这种字节串里读不出任何进度，不动它 App 就永远开不了库
        assertEquals(
            Verdict.QUARANTINE,
            LibrarySelfCheck.verdict(
                filePresent = true,
                sqliteHeaderOk = false,
                integrityOk = false,
                // 就算这里声称"进度读得到且有 50 行"，魔数不对也说明这文件根本不可信
                progressReadable = true,
                progressRows = 50
            )
        )
    }

    @Test
    fun `结构完好照常开库`() {
        assertEquals(
            Verdict.HEALTHY,
            LibrarySelfCheck.verdict(
                filePresent = true,
                sqliteHeaderOk = true,
                integrityOk = true,
                progressReadable = true,
                progressRows = 0
            )
        )
    }

    @Test
    fun `坏了但读得到进度就复制留证`() {
        // 判据从"不动"改成"复制"：设备实测过 Room 接手必删，不动等于连残骸都不留
        assertEquals(
            Verdict.COPY_ASIDE_AND_REPORT,
            LibrarySelfCheck.verdict(
                filePresent = true,
                sqliteHeaderOk = true,
                integrityOk = false,
                progressReadable = true,
                progressRows = 1
            )
        )
    }

    @Test
    fun `进度读不到等于可能有 挪走就丢了`() {
        // 方向性判据：查询抛了/表不在，不能折算成"0 行进度"，那是最激进的解释
        assertEquals(
            Verdict.COPY_ASIDE_AND_REPORT,
            LibrarySelfCheck.verdict(
                filePresent = true,
                sqliteHeaderOk = true,
                integrityOk = false,
                progressReadable = false,
                progressRows = LibrarySelfCheck.ROWS_UNKNOWN
            )
        )
    }

    @Test
    fun `确认坏了又确认没有进度才允许挪走`() {
        assertEquals(
            Verdict.QUARANTINE,
            LibrarySelfCheck.verdict(
                filePresent = true,
                sqliteHeaderOk = true,
                integrityOk = false,
                progressReadable = true,
                progressRows = 0
            )
        )
    }

    @Test
    fun `残骸改名带时刻且不覆盖前一份`() {
        val name = LibrarySelfCheck.quarantineName("redtv.db", "20261010-0912")
        assertEquals("redtv.db.corrupt-20261010-0912", name)
        // 时刻不同就是不同文件：上一次的现场要留着供人工取证
        assertFalse(
            name == LibrarySelfCheck.quarantineName("redtv.db", "20261010-0913")
        )
    }

    @Test
    fun `认得出真正的 SQLite 文件头`() {
        val file = File.createTempFile("redtv-selfcheck", ".db")
        file.deleteOnExit()
        file.writeBytes("SQLite format 3".toByteArray() + 0.toByte() + ByteArray(4096))
        assertTrue(LibrarySelfCheck.hasSqliteHeader(file))
    }

    @Test
    fun `半截文件和垃圾文件都认不出`() {
        // 拷到一半断电留下的正是这种"看着像库"的东西
        val truncated = File.createTempFile("redtv-selfcheck-part", ".db")
        truncated.deleteOnExit()
        truncated.writeBytes("SQLite format 3".toByteArray())
        assertFalse(LibrarySelfCheck.hasSqliteHeader(truncated))

        val garbage = File.createTempFile("redtv-selfcheck-junk", ".db")
        garbage.deleteOnExit()
        garbage.writeText("这不是数据库")
        assertFalse(LibrarySelfCheck.hasSqliteHeader(garbage))
    }

    @Test
    fun `复制留证只拷不删，字节逐条对得上`() {
        val (source, target) = tempPair("copy")
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        source.writeBytes(bytes)
        assertNull(LibrarySelfCheck.copyAside(source, target))
        assertArrayEquals(bytes, target.readBytes())
        // 删原件是调用方看到成功之后的动作：函数自己删，"先删后拷"这种顺序错就无从验证了
        assertTrue(source.exists())
    }

    @Test
    fun `同名残骸不覆盖`() {
        val (source, target) = tempPair("collide")
        source.writeBytes(ByteArray(1024) { 7 })
        target.writeText("上一次的现场")
        assertNotNull(LibrarySelfCheck.copyAside(source, target))
        // 顶掉上一份残骸等于抹掉一次取证机会，所以失败时它必须还是原来那句话
        assertEquals("上一次的现场", target.readText())
    }

    @Test
    fun `原件不见了要报原因不能报成功`() {
        val (source, target) = tempPair("missing")
        assertNotNull(LibrarySelfCheck.copyAside(source, target))
        assertFalse(target.exists())
    }

    @Test
    fun `横幅把残骸位置进度条数和下一步一次说全`() {
        val notice = LibrarySelfCheck.recoveryNotice("redtv.db.corrupt-20261010-1346", 8)
        assertTrue(notice, notice.contains("redtv.db.corrupt-20261010-1346"))
        assertTrue(notice, notice.contains("8 条观看进度"))
        // 这条路是设置页里看得见的原名，换成别的说法老人就找不到出口
        assertTrue(notice, notice.contains("设置 → 片库备份 → 从备份恢复"))
        assertTrue(notice, notice.contains("不自动采集"))
    }

    @Test
    fun `进度读不出来时不硬判成丢了`() {
        // 读不到不等于"没有"，也不等于"确定没了"：措辞得停在"多半"
        val notice = LibrarySelfCheck.recoveryNotice("redtv.db.corrupt-x", LibrarySelfCheck.ROWS_UNKNOWN)
        assertTrue(notice, notice.contains("读不出来"))
        assertFalse(notice, notice.contains("条观看进度"))
    }

    @Test
    fun `副本没留下时横幅不谎报残骸位置`() {
        // 磁盘放不下是最现实的失败：这时候写"留在 xxx"就是指着个不存在的文件让人查
        val notice = LibrarySelfCheck.recoveryNotice(null, 3)
        assertFalse(notice, notice.contains("留在"))
        assertTrue(notice, notice.contains("没能留下来"))
        // 进度照样能从 U 盘备份找回，所以那条出路跟残骸在不在无关
        assertTrue(notice, notice.contains("从备份恢复"))
    }

    /** 造两个不存在的同名前缀临时文件路径：copyAside 自己负责创建目标，所以两个都不该预先存在 */
    private fun tempPair(tag: String): Pair<File, File> {
        val dir = File(System.getProperty("java.io.tmpdir"), "redtv-copyaside-$tag-${System.nanoTime()}")
        dir.mkdirs()
        dir.deleteOnExit()
        val source = File(dir, "redtv.db")
        val target = File(dir, "redtv.db.corrupt-20261010-1346")
        source.deleteOnExit()
        target.deleteOnExit()
        return source to target
    }
}
