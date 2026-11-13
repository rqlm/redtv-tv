package com.redtv.tv.core.data

import com.redtv.tv.core.data.LibraryBackupGate.RestoreVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryBackupGateTest {

    @Test
    fun `文件名与时刻往返`() {
        assertEquals("redtv-20261009-1930.db", LibraryBackupGate.fileName("20261009-1930"))
        assertEquals("20261009-1930", LibraryBackupGate.stampOf("redtv-20261009-1930.db"))
    }

    @Test
    fun `别人家的库文件不进恢复列表`() {
        // 预置库本身、TVBox 的 cache.db、改过后缀的、大写后缀的，都不该被当成一份可恢复的备份
        assertNull(LibraryBackupGate.stampOf("redtv.db"))
        assertNull(LibraryBackupGate.stampOf("cache.db"))
        assertNull(LibraryBackupGate.stampOf("redtv-20261009-1930.db.bak"))
        assertNull(LibraryBackupGate.stampOf("redtv-20261009-1930.DB"))
        assertNull(LibraryBackupGate.stampOf("redtv-20261009.db"))
        assertNull(LibraryBackupGate.stampOf("redtv-2026100-19300.db"))
    }

    @Test
    fun `自验不合格的导出件改名后不进恢复列表`() {
        // 自验不过的成品改名成 "<原名>.rejected" 留在盘上供取证；正则整串匹配，
        // 后缀一变就不再是"可恢复备份"，既不会被 listBackups 列出，也不会被误当成一份可用备份
        assertNull(LibraryBackupGate.stampOf("redtv-20261020-1530.db.rejected"))
    }

    @Test
    fun `正常导出件仍能取出时刻（反向对照）`() {
        // 防上一条因为文件名规则整体坏掉（比如 stampOf 恒返回 null）而假绿
        assertEquals(
            "20261020-1530",
            LibraryBackupGate.stampOf(LibraryBackupGate.fileName("20261020-1530"))
        )
    }

    @Test
    fun `展示用时刻补分隔符`() {
        assertEquals("2026-10-09 19:30", LibraryBackupGate.readableStamp("20261009-1930"))
    }

    @Test
    fun `形状不对的时刻原样回显而不是切出错字`() {
        assertEquals("20261009", LibraryBackupGate.readableStamp("20261009"))
    }

    @Test
    fun `五道闸全过才放行`() {
        assertEquals(
            RestoreVerdict.OK,
            LibraryBackupGate.restoreVerdict(
                filePresent = true, canRead = true, sqliteHeaderOk = true,
                integrityOk = true, schemaHashOk = true
            )
        )
    }

    @Test
    fun `闸门按优先级短路`() {
        // 后面的项全给 false：只要前一道闸已经拦住，判出的就该是前一道
        assertEquals(
            RestoreVerdict.NO_FILE,
            LibraryBackupGate.restoreVerdict(false, false, false, false, false)
        )
        assertEquals(
            RestoreVerdict.NOT_READABLE,
            LibraryBackupGate.restoreVerdict(true, false, false, false, false)
        )
        assertEquals(
            RestoreVerdict.NOT_SQLITE,
            LibraryBackupGate.restoreVerdict(true, true, false, false, false)
        )
        assertEquals(
            RestoreVerdict.CORRUPT,
            LibraryBackupGate.restoreVerdict(true, true, true, false, false)
        )
        // schema 对不上时 Room 会崩在"覆盖之后"的开库那一刻，所以这一道必须在覆盖之前就把话说明白
        assertEquals(
            RestoreVerdict.SCHEMA_MISMATCH,
            LibraryBackupGate.restoreVerdict(true, true, true, true, false)
        )
    }

    @Test
    fun `进度改写用 IS NOT 而不是尖括号不等`() {
        // "device_id <> ?" 会把 device_id 为 NULL 的历史行判成 unknown 而漏掉，
        // 那些行同样不会出现在本机的继续观看里
        assertEquals(
            "UPDATE tb_watch_progress SET device_id = ? WHERE device_id IS NOT ?",
            LibraryBackupGate.RETAG_PROGRESS_SQL
        )
        assertEquals(
            "SELECT COUNT(*) FROM tb_watch_progress WHERE device_id IS NOT ?",
            LibraryBackupGate.RETAG_COUNT_SQL
        )
    }

    @Test
    fun `活片计数与墓碑口径一致`() {
        // 项目口径：deleted=1 必带 status=0，两个条件都要写，只写一个会把墓碑数进活片
        assertEquals(
            "SELECT COUNT(*) FROM tb_video WHERE status = 1 AND deleted = 0",
            LibraryBackupGate.LIVE_COUNT_SQL
        )
    }

    @Test
    fun `导出前水线并入校验：忙或有帧没并回主库都不算成`() {
        // wal_checkpoint 的结果行 (busy, log, checkpointed)。2026-10-11 现场：
        // 迁移后的 3 部回退与 14 个补种源全不在导出里——就在库里；不校验这一行的备份
        // 会静默缺最近的写入，而接收备份的那台机器没人能看出它少了什么
        assertTrue(LibraryBackupGate.checkpointComplete(busy = 0, log = 0, checkpointed = 0))
        assertTrue(LibraryBackupGate.checkpointComplete(busy = 0, log = 42, checkpointed = 42))
        assertFalse(LibraryBackupGate.checkpointComplete(busy = 1, log = 42, checkpointed = 0))
        assertFalse(LibraryBackupGate.checkpointComplete(busy = 0, log = 42, checkpointed = 21))
        assertFalse(LibraryBackupGate.checkpointComplete(busy = 1, log = 0, checkpointed = 0))
    }

    @Test
    fun `水位线重试第一次成功就不再等`() {
        var probes = 0
        var waits = 0

        val settled = LibraryBackupGate.settle(
            attempts = 3,
            delayMs = 250L,
            probe = {
                probes += 1
                true
            },
            wait = { waits += 1 }
        )

        assertTrue(settled)
        assertEquals(1, probes)
        assertEquals(0, waits)
    }

    @Test
    fun `水位线重试第三次才成功`() {
        var probes = 0
        val waits = mutableListOf<Long>()

        val settled = LibraryBackupGate.settle(
            attempts = 3,
            delayMs = 250L,
            probe = {
                probes += 1
                probes == 3
            },
            wait = { waits.add(it) }
        )

        assertTrue(settled)
        assertEquals("只该探三次", 3, probes)
        assertEquals(listOf(250L, 250L), waits)
    }

    @Test
    fun `水位线试满仍未并回判失败`() {
        var probes = 0
        var waits = 0

        val settled = LibraryBackupGate.settle(
            attempts = 3,
            delayMs = 250L,
            probe = {
                probes += 1
                false
            },
            wait = { waits += 1 }
        )

        assertFalse(settled)
        assertEquals("试满三次才算失败", 3, probes)
        assertEquals("最后一次失败后不再等", 2, waits)
    }

    @Test
    fun `列表侧版本对不上必须在开库前判出来`() {
        // 跨版本/别的 App 的库：identity_hash 对不上时 Room 会崩在"覆盖之后"的开库那一刻，
        // 列表阶段就要把按钮关掉，不能等到用户按了恢复才发现
        assertEquals(
            RestoreVerdict.SCHEMA_MISMATCH,
            LibraryBackupGate.listingVerdict(
                filePresent = true, canRead = true, sqliteHeaderOk = true,
                openOk = true, schemaHashOk = false
            )
        )
        assertEquals(
            RestoreVerdict.OK,
            LibraryBackupGate.listingVerdict(
                filePresent = true, canRead = true, sqliteHeaderOk = true,
                openOk = true, schemaHashOk = true
            )
        )
    }

    @Test
    fun `列表侧闸门按优先级短路`() {
        assertEquals(
            RestoreVerdict.NO_FILE,
            LibraryBackupGate.listingVerdict(false, false, false, false, false)
        )
        assertEquals(
            RestoreVerdict.NOT_READABLE,
            LibraryBackupGate.listingVerdict(true, false, false, false, false)
        )
        assertEquals(
            RestoreVerdict.NOT_SQLITE,
            LibraryBackupGate.listingVerdict(true, true, false, false, false)
        )
        // 开库都失败了就不必再谈指纹：报损坏比报"版本对不上"更接近事实
        assertEquals(
            RestoreVerdict.CORRUPT,
            LibraryBackupGate.listingVerdict(true, true, true, false, false)
        )
    }
}
