package com.redtv.tv.core.data

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryBackupRestoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val context = mockk<Context>()
    private val saved = mutableMapOf<String, String>()
    private val target by lazy { File(temp.root, "redtv.db") }
    private val staged by lazy { File(temp.root, "redtv-restore-staging.db") }
    private var commitOk = true

    @Before fun setUp() {
        val prefs = mockk<SharedPreferences>()
        every { context.getSharedPreferences("redtv", any()) } returns prefs
        every { context.getDatabasePath(any()) } returns target
        every { context.filesDir } returns temp.root
        every { prefs.getString(any(), any()) } answers { saved[firstArg()] ?: secondArg() }
        every { prefs.edit() } answers {
            val editor = mockk<SharedPreferences.Editor>()
            val changes = mutableMapOf<String, String?>()
            every { editor.putString(any(), any()) } answers {
                changes[firstArg()] = secondArg()
                editor
            }
            every { editor.remove(any()) } answers { changes[firstArg()] = null; editor }
            fun persist() = changes.forEach { (k, v) -> if (v == null) saved.remove(k) else saved[k] = v }
            every { editor.commit() } answers { if (commitOk) persist(); commitOk }
            every { editor.apply() } answers { persist() }
            editor
        }
        target.writeText("current")
        staged.writeText("invalid")
        saved["pending_restore"] = staged.absolutePath
    }

    @Test fun failedRecheckConsumesEvenLegacyRequestBeforeNextBoot() {
        val backup = LibraryBackup(context)
        assertFalse(backup.applyPendingRestore())
        assertEquals("current", target.readText())
        assertFalse(backup.hasPendingRestore())
        val notice = LibraryBackup(context).restoreStatus.value.notice!!
        assertTrue(notice.contains("不会自动重试"))
        target.appendText("-watched")
        assertFalse(LibraryBackup(context).applyPendingRestore())
        assertEquals("current-watched", target.readText())
    }

    @Test fun reenterCancelThenRestartNeverTouchesTheCurrentLibrary() = runBlocking {
        saved["pending_restore_stamp"] = "20261230-120103-0002"
        val backup = LibraryBackup(context)
        val stamp = backup.restoreStatus.value.stamp!!
        assertEquals("20261230-120103-0002", stamp)
        assertFalse(backup.cancelPendingRestore("20261230-120103-0001"))
        assertTrue(staged.exists())
        File(staged.path + "-wal").writeText("wal")
        File(staged.path + "-shm").writeText("shm")
        assertTrue(backup.cancelPendingRestore(stamp))
        assertFalse(staged.exists())
        assertFalse(File(staged.path + "-wal").exists())
        assertFalse(File(staged.path + "-shm").exists())
        assertNull(backup.restoreStatus.value.stamp)
        assertFalse(LibraryBackup(context).applyPendingRestore())
        assertEquals("current", target.readText())
    }

    @Test fun crashAfterConsumingRequestStillRecoversOrphanedDatabase() {
        saved.clear()
        val before = File(temp.root, LibrarySwap.BEFORE_NAME)
        assertTrue(target.renameTo(before))
        File(before.path + "-wal").writeText("tail")
        assertFalse(LibraryBackup(context).applyPendingRestore())
        assertEquals("current", target.readText())
        assertEquals("tail", File(target.path + "-wal").readText())
    }

    @Test fun failedPreferenceWriteCannotLeaveARetryableStagedCopy() {
        commitOk = false
        assertFalse(LibraryBackup(context).applyPendingRestore())
        assertFalse(staged.exists())
        assertEquals("current", target.readText())
        commitOk = true
        assertFalse(LibraryBackup(context).applyPendingRestore())
        assertFalse(LibraryBackup(context).hasPendingRestore())
    }

    @Test fun missingOrEmptyStagingIsReportedAndNeverRetried() {
        staged.writeBytes(byteArrayOf())
        val backup = LibraryBackup(context)
        assertFalse(backup.applyPendingRestore())
        assertNotNull(backup.restoreStatus.value.notice)
        assertFalse(backup.hasPendingRestore())
        assertEquals("current", target.readText())
    }

    @Test fun malformedMarkerDoesNotMakeAnUnrelatedFileACleanupTarget() {
        saved["pending_restore"] = target.absolutePath
        val backup = LibraryBackup(context)
        assertFalse(backup.applyPendingRestore())
        assertFalse(backup.hasPendingRestore())
        assertEquals("current", target.readText())
    }
}
