package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P3-1 + P3-2：导出空间余量与落点选择的纯函数守卫。
 *
 * P3-1（DL-4）：导出余量原先是固定 4MB。库较大时，自验开库会生成 -wal/-shm，
 * 固定余量可能不够，极端下自验阶段才爆空间。改为按库大小取比例，并保留下限。
 *
 * P3-2（DL-5）：导出落点原先只认 candidateVolumes 里第一个可写卷，其余可写分区不再检查。
 * 改为遍历所有可写卷，优先取空间充足的；都不足时取可用空间最大的（NO_SPACE 据此报数）。
 */
class LibraryBackupMarginAndVolumeGuardTest {

    @Test
    fun `余量随库大小按比例增长且不低于下限`() {
        val floor = LibraryBackupGate.MIN_EXPORT_SPACE_MARGIN_BYTES
        // 小库：取下限
        assertTrue(LibraryBackupGate.exportSpaceMargin(1L * 1024 * 1024) >= floor)
        // 大库：按比例，且大于固定 4MB
        val big = LibraryBackupGate.exportSpaceMargin(200L * 1024 * 1024)
        assertTrue("大库余量应超过固定 4MB，实际 $big", big > 4L * 1024 * 1024)
        // 比例单调：库越大余量越大
        assertTrue(LibraryBackupGate.exportSpaceMargin(100L * 1024 * 1024) <= big)
    }

    @Test
    fun `无候选卷时落点选择返回空`() {
        assertNull(LibraryBackupGate.pickWritableVolume(emptyList(), requiredBytes = 100L))
    }

    @Test
    fun `优先返回首个空间充足的卷`() {
        // 第一个充足（100 够 50），即便后面有更大的也选第一个
        assertEquals(0, LibraryBackupGate.pickWritableVolume(listOf(100L, 999L), requiredBytes = 50L))
        // 第一个不足，第二个充足 → 选第二个
        assertEquals(1, LibraryBackupGate.pickWritableVolume(listOf(10L, 999L), requiredBytes = 50L))
    }

    @Test
    fun `都不足时返回可用空间最大的卷`() {
        // 都不足：取最大可用空间的那个下标
        assertEquals(2, LibraryBackupGate.pickWritableVolume(listOf(10L, 20L, 30L), requiredBytes = 100L))
        // 最大值并列时返回第一个
        assertEquals(0, LibraryBackupGate.pickWritableVolume(listOf(30L, 10L, 30L), requiredBytes = 100L))
    }
}