package com.redtv.tv.core.data

import com.redtv.tv.core.data.LibraryBackup.Failure
import com.redtv.tv.core.data.LibraryBackup.Volume
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LibraryBackupDestinationTest {
    private val usb = Volume(File("usb"), "U 盘", true)
    private val local = Volume(File("local"), "本机", false)

    @Test fun scanCanRecommendLocalButTheExportCannotSwitchVolumes() {
        val volumes = listOf(usb, local)
        val free = mapOf(usb to 50L, local to 200L)
        val pick = LibraryBackupGate.destination(volumes, 100L, null, free::get)
        assertEquals(local, pick.volume)
        assertNull(pick.failure)
        val full = LibraryBackupGate.destination(volumes, 100L, usb, free::get)
        assertEquals(usb, full.volume)
        assertEquals(Failure.NO_SPACE(100L, 50L), full.failure)
    }

    @Test fun removedOrReadOnlyTargetNeverFallsBackToAnotherDevice() {
        val removed = LibraryBackupGate.destination(listOf(local), 10L, usb) { error("不得探写本机") }
        assertNull(removed.volume)
        assertEquals(Failure.NO_TARGET, removed.failure)
        val readOnly = LibraryBackupGate.destination(listOf(usb, local), 10L, usb) { null }
        assertEquals(Failure.NO_TARGET, readOnly.failure)
    }
}
