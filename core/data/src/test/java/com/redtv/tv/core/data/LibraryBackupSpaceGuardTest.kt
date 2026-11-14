package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 导出空间预检：判据是纯函数，坏在"写满盘才发现"代价是一次失败的导出和一句没有信息量的提示。 */
class LibraryBackupSpaceGuardTest {

    @Test
    fun `空间充足时放行`() {
        assertTrue(LibraryBackupGate.spaceSufficient(requiredBytes = 100L, availableBytes = 200L))
    }

    @Test
    fun `空间不足时拒绝并保留所需与可用字节`() {
        val required = 100L
        val available = 60L

        assertFalse(LibraryBackupGate.spaceSufficient(required, available))

        val failure = LibraryBackup.Failure.NO_SPACE(required, available)
        assertEquals(required, failure.requiredBytes)
        assertEquals(available, failure.availableBytes)
    }

    @Test
    fun `可用空间恰好等于所需时放行`() {
        assertTrue(LibraryBackupGate.spaceSufficient(requiredBytes = 100L, availableBytes = 100L))
    }

    @Test
    fun `可用空间读不到为零时拒绝`() {
        assertFalse(LibraryBackupGate.spaceSufficient(requiredBytes = 100L, availableBytes = 0L))
    }
}
