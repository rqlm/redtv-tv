package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.BlockedPageDto
import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.data.ReviewQueueDto
import com.redtv.tv.core.data.LibraryBackup
import com.redtv.tv.core.data.LibraryBackupGate
import com.redtv.tv.core.data.LibraryBackupGate.RestoreVerdict
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.StorageDto
import com.redtv.tv.core.di.AppNoticer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainRule = com.redtv.tv.MainDispatcherRule(testDispatcher)

    private val repo = mockk<LocalRepository>()
    private val backup = mockk<LibraryBackup>()
    private val restoreStatus = kotlinx.coroutines.flow.MutableStateFlow(LibraryBackup.RestoreStatus())
    private val noticed = mockk<AppNoticer>(relaxed = true)

    init {
        // relaxed mock 对 StateFlow 返回的是裸 mock，.value 取出来是 Object；
        // VM 的 init 会读这一格，不 stub 就是一条 ClassCastException
        every { noticed.libraryRecoveryNotice } returns kotlinx.coroutines.flow.MutableStateFlow(null)
    }

    private val sites = listOf(SourceSiteDto(id = 1, name = "天堂资源", apiUrl = "https://s.com/api"))
    private val finished = listOf(ProgressItemDto(videoId = 7, title = "亮剑", finished = true))

    /**
     * 每个用例构造 ViewModel 都会走一遍 loadAll，四块内容和备份的默认桩先给齐，
     * 别让无关用例撞上 no answer found；用例自己要改的桩在后面覆盖这里。
     */
    @Before
    fun stubDefaults() {
        stubLoad()
        coEvery { repo.countReviewPending() } returns Result.success(0)
        every { backup.needsRuntimePermission() } returns false
        every { backup.hasStoragePermission() } returns false
        every { backup.restoreStatus } returns restoreStatus
        coEvery { backup.scan() } returns LibraryBackup.Scan(null, emptyList())
    }

    private fun stubLoad(
        storage: StorageDto = StorageDto(imageCacheBytes = 1024, libraryBytes = 2048)
    ) {
        coEvery { repo.getSourceSites() } returns Result.success(sites)
        coEvery { repo.getFinishedWatch() } returns Result.success(finished)
        coEvery { repo.getStorageStats() } returns Result.success(storage)
    }

    @Test
    fun lateCacheNoticeDoesNotReplaceBackupFeedback() = runTest(testDispatcher) {
        coEvery { repo.clearImageCache() } coAnswers { delay(500); Result.failure(Exception("disk")) }
        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()
        vm.clearImageCache()
        advanceTimeBy(1)
        vm.acknowledgeRecovery()
        val backupResult = vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)
        assertTrue(backupResult != null)
        advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(backupResult, state.noticeFor(SettingsNotice.Section.BACKUP))
        vm.clearNotice(requireNotNull(backupResult))
        assertEquals(null, vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP))
        assertTrue(vm.uiState.value.noticeFor(SettingsNotice.Section.STORAGE) != null)
        assertTrue(state.noticeFor(SettingsNotice.Section.STORAGE)!!.text.contains("失败"))
    }

    @Test
    fun leavingReviewWhilePurgeIsPendingStillUpdatesTheRailOnlyOnce() = runTest(testDispatcher) {
        val row = ReviewItemDto(videoId = 31, title = "测试待查")
        coEvery { repo.getReviewQueue() } returns Result.success(
            ReviewQueueDto(items = listOf(row))
        )
        coEvery { repo.getBlockedPage() } returns Result.success(BlockedPageDto())
        var count = 1
        coEvery { repo.countReviewPending() } coAnswers { Result.success(count) }
        coEvery { repo.purgeReviewed(row) } coAnswers {
            delay(500)
            count = 0
            Result.success(2)
        }
        val settings = SettingsViewModel(repo, backup, noticed)
        val review = ReviewViewModel(repo, noticed)
        advanceUntilIdle()
        val panel = launch {
            settings.observeReview(review.uiState)
            settings.observeReview(review.uiState)
            kotlinx.coroutines.awaitCancellation()
        }
        advanceTimeBy(1)
        review.purge(row)
        review.confirmPurge(requireNotNull(review.uiState.value.pendingPurge))
        advanceTimeBy(10)
        panel.cancel()
        assertEquals(1, settings.uiState.value.reviewPending)
        advanceUntilIdle()
        assertTrue(review.uiState.value.items.isEmpty())
        assertEquals("无待查", settings.uiState.value.pendingSummary)
        coVerify(exactly = 1) { repo.getFinishedWatch() }
        coVerify(exactly = 1) { repo.getStorageStats() }
        coVerify(exactly = 3) { repo.countReviewPending() }
    }

    @Test
    fun resumeDuringInitialLoadDoesNotReadEverySectionTwice() = runTest(testDispatcher) {
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadAll()
        advanceUntilIdle()
        coVerify(exactly = 1) { repo.getSourceSites() }
        coVerify(exactly = 1) { repo.getFinishedWatch() }
        assertEquals(sites, vm.uiState.value.sources)
    }

    @Test
    fun rescanningAfterDriveRemovalClearsTheArmedSelection() = runTest(testDispatcher) {
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.selectBackup(entry())
        vm.requestRestore()
        vm.loadBackup()
        advanceTimeBy(1)
        assertFalse(vm.uiState.value.backup.armed)
        assertEquals(null, vm.uiState.value.backup.selected)
        vm.requestRestore()
        advanceUntilIdle()
        coVerify(exactly = 0) { backup.stageRestore(any(), any()) }
    }

    @Test
    fun slowScanCannotAuthorizeAnUnseenDestination() = runTest(testDispatcher) {
        val old = entry()
        val fresh = entry("20261009-1931")
        var initial = true
        coEvery { backup.scan() } coAnswers {
            if (initial) {
                initial = false
                delay(500)
                LibraryBackup.Scan(usbVolume, listOf(old))
            } else {
                LibraryBackup.Scan(usbVolume, listOf(fresh, old))
            }
        }
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Saved(usbVolume, fresh.stamp, 2, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceTimeBy(1)
        vm.exportLibrary()
        advanceUntilIdle()
        coVerify(exactly = 0) { backup.export(any()) }
        vm.exportLibrary()
        advanceUntilIdle()
        val state = vm.uiState.value.backup
        assertEquals(listOf(fresh, old), state.entries)
        assertFalse(state.scanning || state.busy)
    }

    @Test
    fun exportingCannotLeaveAStaleRestoreConfirmationAfterTheListChanges() = runTest(testDispatcher) {
        val old = entry()
        val fresh = entry("20261009-1931")
        coEvery { backup.scan() } returnsMany listOf(
            LibraryBackup.Scan(usbVolume, listOf(old)),
            LibraryBackup.Scan(usbVolume, listOf(fresh))
        )
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Saved(usbVolume, fresh.stamp, 2, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(old)
        vm.requestRestore()
        vm.exportLibrary()
        advanceTimeBy(1)
        val state = vm.uiState.value.backup
        assertEquals(listOf(fresh), state.entries)
        assertEquals(null, state.selected)
        assertFalse(state.armed)
        vm.requestRestore()
        advanceUntilIdle()
        coVerify(exactly = 0) { backup.stageRestore(any(), any()) }
    }

    @Test
    fun rejectedReplacementRemovesPreviousRestartPrompt() = runTest(testDispatcher) {
        restoreStatus.value = LibraryBackup.RestoreStatus(stamp = "20261009-1930")
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.backup.staged)
        coEvery { backup.stageRestore(any(), any()) } coAnswers {
            restoreStatus.value = LibraryBackup.RestoreStatus()
            LibraryBackup.Restore.Blocked(RestoreVerdict.NOT_READABLE)
        }
        vm.selectBackup(entry())
        repeat(2) { vm.requestRestore() }
        assertFalse("替换期间不能提示用户立刻重启", vm.uiState.value.backup.staged)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.staged)
    }

    @Test
    fun pendingDateSurvivesReentryAndCancelIsSingleUse() = runTest(testDispatcher) {
        val stamp = "20261230-120103-0002"
        restoreStatus.value = LibraryBackup.RestoreStatus(stamp)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        assertEquals(stamp, vm.uiState.value.backup.restore.stamp)
        val reopened = SettingsViewModel(repo, backup, noticed)
        assertTrue(reopened.canRestart(stamp))
        assertFalse(reopened.canRestart("20261230-120103-0001"))
        coEvery { backup.cancelPendingRestore(stamp) } coAnswers {
            delay(500)
            restoreStatus.value = LibraryBackup.RestoreStatus()
            true
        }
        reopened.cancelRestore(stamp)
        reopened.cancelRestore(stamp)
        assertFalse(reopened.canRestart(stamp))
        advanceUntilIdle()
        assertFalse(reopened.uiState.value.backup.staged)
        assertFalse(vm.uiState.value.backup.staged)
        assertTrue(reopened.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)!!.text.contains("已取消"))
        coVerify(exactly = 1) { backup.cancelPendingRestore(stamp) }
    }

    @Test
    fun pendingRestoreCanBeCancelledWhileExportKeepsItsOwnLock() = runTest(testDispatcher) {
        val stamp = "20261230-120103-0001"
        restoreStatus.value = LibraryBackup.RestoreStatus(stamp)
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, emptyList())
        coEvery { backup.export(usbVolume) } coAnswers {
            delay(500)
            LibraryBackup.Export.Saved(usbVolume, stamp, 1, 0)
        }
        coEvery { backup.cancelPendingRestore(stamp) } coAnswers {
            restoreStatus.value = LibraryBackup.RestoreStatus()
            true
        }
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        vm.cancelRestore(stamp)
        advanceTimeBy(1)
        assertFalse(vm.uiState.value.backup.staged)
        assertEquals(BackupOperation.EXPORT, vm.uiState.value.backup.operation)
        assertFalse(vm.canRestart(stamp))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.busy)
        assertFalse(vm.uiState.value.backup.staged)
    }

    @Test
    fun bootFailureStaysVisibleAfterScanAndHasNoRestartAction() = runTest(testDispatcher) {
        val vm = SettingsViewModel(repo, backup, noticed)
        val message = "未通过复检，不会自动重试"
        restoreStatus.value = LibraryBackup.RestoreStatus(notice = message)
        vm.loadBackup()
        advanceUntilIdle()
        assertEquals(message, vm.uiState.value.backup.restore.notice)
        assertFalse(vm.uiState.value.backup.staged)
        assertFalse(vm.canRestart(""))
    }

    @Test
    fun restoreAndExportHaveDistinctBusyStates() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))
        coEvery { backup.stageRestore(picked, any()) } returns LibraryBackup.Restore.NotScheduled
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Failed(LibraryBackup.Failure.IO_ERROR)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(picked)
        repeat(2) { vm.requestRestore() }
        assertEquals(BackupOperation.RESTORE, vm.uiState.value.backup.operation)
        assertFalse(vm.exportLibrary())
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.staged)
        assertTrue(vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)!!.text.contains("未安排"))
        vm.exportLibrary()
        assertEquals(BackupOperation.EXPORT, vm.uiState.value.backup.operation)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.busy)
        coVerify(exactly = 1) { backup.export(any()) }
    }

    @Test
    fun failedCacheClearPreservesUsageAndReportsFailure() = runTest(testDispatcher) {
        coEvery { repo.clearImageCache() } returns Result.failure(Exception("disk error"))
        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()
        vm.clearImageCache()
        advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(1024L, state.storage.imageCacheBytes)
        assertEquals(SettingsNotice.Section.STORAGE, state.noticeFor(SettingsNotice.Section.STORAGE)?.section)
        assertTrue(state.noticeFor(SettingsNotice.Section.STORAGE)!!.text.contains("失败"))
    }

    @Test
    fun repeatedConfirmCannotRearmOrChangeTargetWhileRestoring() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.stageRestore(picked, any()) } returns LibraryBackup.Restore.Staged(2, 0, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.selectBackup(picked)
        repeat(3) { vm.requestRestore() }
        assertTrue(vm.uiState.value.backup.busy)
        assertFalse(vm.uiState.value.backup.armed)
        vm.selectBackup(picked.copy(liveCount = 18))
        assertEquals(picked, vm.uiState.value.backup.selected)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.armed)
        coVerify(exactly = 1) { backup.stageRestore(picked, any()) }
    }

    @Test
    fun `进入设置页一次读齐三块内容`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.countReviewPending() } returns Result.success(3)

        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.isLoading)
        assertEquals(sites, s.sources)
        assertEquals(finished, s.finished)
        assertEquals(1024L, s.storage.imageCacheBytes)
        assertEquals(2048L, s.storage.libraryBytes)
        assertEquals(3, s.reviewPending)
    }

    @Test
    fun `待查数读失败时设置页照常出来`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.countReviewPending() } returns Result.failure(Exception("db locked"))

        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(0, vm.uiState.value.reviewPending)
    }

    @Test
    fun `某块读失败不该把整页卡在加载态`() = runTest(testDispatcher) {
        coEvery { repo.getSourceSites() } returns Result.success(sites)
        coEvery { repo.getFinishedWatch() } returns Result.failure(Exception("db locked"))
        coEvery { repo.getStorageStats() } returns Result.success(StorageDto())
        coEvery { repo.countReviewPending() } returns Result.success(0)

        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(sites, vm.uiState.value.sources)
        assertTrue(vm.uiState.value.finished.isEmpty())
    }

    @Test
    fun `复查面板改完库只重读待查数`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.countReviewPending() } returnsMany listOf(
            Result.success(364),
            Result.success(363)
        )

        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()
        assertEquals(364, vm.uiState.value.reviewPending)

        vm.refreshReviewPending()
        advanceUntilIdle()

        assertEquals(363, vm.uiState.value.reviewPending)
        // 只该重读那一个数：整页重载会把左侧列表和存储读数一起晃一遍
        coVerify(exactly = 1) { repo.getSourceSites() }
        coVerify(exactly = 2) { repo.countReviewPending() }
    }

    @Test
    fun `待查数刷新失败时保留原值`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.countReviewPending() } returns Result.success(364)

        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()

        coEvery { repo.countReviewPending() } returns Result.failure(Exception("db locked"))
        vm.refreshReviewPending()
        advanceUntilIdle()

        assertEquals("读失败不该把屏幕上的数抹成 0", 364, vm.uiState.value.reviewPending)
    }

    @Test
    fun `清理图片缓存后重读占用`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.clearImageCache() } returns Result.success(Unit)
        coEvery { repo.getStorageStats() } returnsMany listOf(
            Result.success(StorageDto(imageCacheBytes = 1024, libraryBytes = 2048)),
            Result.success(StorageDto(imageCacheBytes = 0, libraryBytes = 2048))
        )

        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()
        vm.clearImageCache()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(0L, s.storage.imageCacheBytes)
        // 片库不是缓存：清理动作一点都不能碰它
        assertEquals(2048L, s.storage.libraryBytes)
        // 这句话必须归位到「存储空间」板块，跟着别的板块走就等于用户没看到反馈
        assertEquals(SettingsNotice.Section.STORAGE, s.noticeFor(SettingsNotice.Section.STORAGE)?.section)
        coVerify(exactly = 1) { repo.clearImageCache() }
    }

    @Test
    fun `界面读走反馈后把它清空`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.clearImageCache() } returns Result.success(Unit)

        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()
        vm.clearImageCache()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.noticeFor(SettingsNotice.Section.STORAGE) != null)

        vm.clearNotice(requireNotNull(vm.uiState.value.noticeFor(SettingsNotice.Section.STORAGE)))
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(null, vm.uiState.value.noticeFor(SettingsNotice.Section.STORAGE))
    }

    @Test
    fun slowFailedRestoreKeepsTheSameChoiceButRequiresNewConfirmation() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))
        coEvery { backup.stageRestore(picked, any()) } coAnswers {
            delay(500)
            LibraryBackup.Restore.NotScheduled
        }
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(picked)
        repeat(3) { vm.requestRestore() }
        advanceTimeBy(200)
        vm.loadBackup()
        vm.selectBackup(picked.copy(liveCount = 99))
        vm.requestRestore()
        assertEquals(picked, vm.uiState.value.backup.selected)
        advanceUntilIdle()
        assertEquals(picked, vm.uiState.value.backup.selected)
        assertFalse(vm.uiState.value.backup.armed)
        assertFalse(vm.uiState.value.backup.busy)
        vm.loadBackup()
        advanceUntilIdle()
        vm.requestRestore()
        assertTrue(vm.uiState.value.backup.armed)
        coVerify(exactly = 1) { backup.stageRestore(picked, any()) }
        vm.requestRestore()
        advanceUntilIdle()
        coVerify(exactly = 2) { backup.stageRestore(picked, any()) }
    }

    @Test
    fun readFailureAfterExportDoesNotLeaveTheWriteLockOrRepeatTheExport() = runTest(testDispatcher) {
        var scans = 0
        coEvery { backup.scan() } coAnswers {
            if (++scans == 2) throw java.io.IOException()
            LibraryBackup.Scan(usbVolume, listOf(entry()))
        }
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Saved(usbVolume, entry().stamp, 1, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.busy)
        assertTrue(vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)!!.text.contains("已导出"))
        assertTrue(vm.uiState.value.backup.exportProblem!!.contains("重新扫描"))
        vm.loadBackup()
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.backup.exportProblem)
        coVerify(exactly = 1) { backup.export(usbVolume) }
    }

    @Test
    fun cancellationDuringValidationPreventsRegisteringARestore() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.stageRestore(picked, any()) } coAnswers {
            val request = secondArg<LibraryBackup.RestoreRequest>()
            delay(300)
            check(!request.beginCommit())
            LibraryBackup.Restore.Cancelled
        }
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.selectBackup(picked)
        vm.requestRestore()
        vm.cancelRestoreSelection()
        assertEquals(null, vm.uiState.value.backup.selected)
        vm.selectBackup(picked)
        repeat(2) { vm.requestRestore() }
        advanceTimeBy(100)
        repeat(2) { vm.cancelRestoreSelection() }
        assertTrue(vm.uiState.value.backup.cancelling)
        vm.requestRestore()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.busy)
        assertFalse(vm.uiState.value.backup.staged)
        assertTrue(vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)!!.text.contains("已取消"))
        coVerify(exactly = 1) { backup.stageRestore(picked, any()) }
    }

    @Test
    fun onceWritingStartsCancellationMustUseTheRegisteredStamp() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.stageRestore(picked, any()) } coAnswers {
            check(secondArg<LibraryBackup.RestoreRequest>().beginCommit())
            delay(300)
            restoreStatus.value = LibraryBackup.RestoreStatus(stamp = picked.stamp)
            LibraryBackup.Restore.Staged(2, 0, 0)
        }
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.selectBackup(picked)
        repeat(2) { vm.requestRestore() }
        advanceTimeBy(100)
        vm.cancelRestoreSelection()
        assertTrue(vm.uiState.value.backup.restoreWriting)
        assertFalse(vm.uiState.value.backup.cancelling)
        assertFalse(vm.canRestart(picked.stamp))
        advanceUntilIdle()
        assertTrue(vm.canRestart(picked.stamp))
        assertFalse(vm.uiState.value.backup.restoreWriting)
    }

    // ---- 片库备份 ----

    private val usbVolume = LibraryBackup.Volume(
        dir = File("/storage/ABCD-1234/redtv"),
        label = "U 盘",
        portable = true
    )

    private fun entry(stamp: String = "20261009-1930", verdict: RestoreVerdict = RestoreVerdict.OK) =
        LibraryBackup.Entry(
            file = File(usbVolume.dir, LibraryBackupGate.fileName(stamp)),
            stamp = stamp,
            volume = usbVolume,
            liveCount = 876,
            progressCount = 42,
            verdict = verdict
        )

    @Test
    fun `进备份页先问权限再扫盘`() = runTest(testDispatcher) {
        every { backup.needsRuntimePermission() } returns true
        every { backup.hasStoragePermission() } returns false
        restoreStatus.value = LibraryBackup.RestoreStatus(stamp = "20261009-1930")
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(entry()))

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()

        val b = vm.uiState.value.backup
        assertTrue(b.permissionNeeded)
        assertTrue(b.staged)
        assertFalse(b.scanning)
        assertEquals(usbVolume, b.exportVolume)
        assertEquals(1, b.entries.size)
    }

    @Test
    fun `已有权限就不该催用户授权`() = runTest(testDispatcher) {
        every { backup.needsRuntimePermission() } returns true
        every { backup.hasStoragePermission() } returns true

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.backup.permissionNeeded)
    }

    @Test
    fun `仅授权浏览会刷新清单但绝不导出`() = runTest(testDispatcher) {
        every { backup.needsRuntimePermission() } returns true
        coEvery { backup.scan() } returnsMany listOf(
            LibraryBackup.Scan(null, emptyList()), LibraryBackup.Scan(usbVolume, listOf(entry()))
        )
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Saved(usbVolume, entry().stamp, 1, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        every { backup.hasStoragePermission() } returns true
        vm.onStoragePermissionResult(granted = true)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.permissionNeeded)
        assertEquals(listOf(entry()), vm.uiState.value.backup.entries)
        coVerify(exactly = 0) { backup.export(any()) }
    }

    @Test
    fun `无可写位置时不能盲写到刚出现的新卷`() = runTest(testDispatcher) {
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Saved(usbVolume, entry().stamp, 1, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        advanceUntilIdle()
        coVerify(exactly = 0) { backup.export(any()) }
        assertFalse(vm.uiState.value.backup.busy)
    }

    @Test
    fun `拒不授权时卡片留着但不白跑一次导出`() = runTest(testDispatcher) {
        every { backup.needsRuntimePermission() } returns true
        every { backup.hasStoragePermission() } returns false

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()

        vm.onStoragePermissionResult(granted = false)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.backup.permissionNeeded)
        coVerify(exactly = 0) { backup.export(any()) }
    }

    @Test
    fun `授权并导出只消耗一次且只写明示位置`() = runTest(testDispatcher) {
        every { backup.needsRuntimePermission() } returns true
        val local = usbVolume.copy(dir = File("/local"), label = "本机")
        coEvery { backup.scan() } returnsMany listOf(
            LibraryBackup.Scan(usbVolume, emptyList()), LibraryBackup.Scan(local, emptyList())
        )
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Saved(usbVolume, entry().stamp, 1, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        assertTrue(vm.exportLibrary())
        assertFalse(vm.exportLibrary())
        coVerify(exactly = 0) { backup.export(any()) }
        every { backup.hasStoragePermission() } returns true
        vm.onStoragePermissionResult(true)
        vm.onStoragePermissionResult(true)
        advanceUntilIdle()
        vm.onStoragePermissionResult(true)
        advanceUntilIdle()
        assertEquals(local, vm.uiState.value.backup.exportVolume)
        coVerify(exactly = 1) { backup.export(usbVolume) }
        coVerify(exactly = 0) { backup.export(local) }
    }

    @Test
    fun `拒绝导出授权后再单独授权不能复活旧请求`() = runTest(testDispatcher) {
        every { backup.needsRuntimePermission() } returns true
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, emptyList())
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        assertTrue(vm.exportLibrary())
        vm.onStoragePermissionResult(false)
        advanceUntilIdle()
        assertTrue(vm.requestBrowsePermission())
        every { backup.hasStoragePermission() } returns true
        vm.onStoragePermissionResult(true)
        advanceUntilIdle()
        coVerify(exactly = 0) { backup.export(any()) }
    }

    @Test
    fun `盘满刷新推荐位置后必须重新同意`() = runTest(testDispatcher) {
        val local = usbVolume.copy(dir = File("/local"), label = "本机")
        coEvery { backup.scan() } returnsMany listOf(
            LibraryBackup.Scan(usbVolume, emptyList()), LibraryBackup.Scan(local, emptyList())
        )
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.Failed(
            LibraryBackup.Failure.NO_SPACE(10_000_000, 1_000_000)
        )
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        advanceUntilIdle()
        assertEquals(local, vm.uiState.value.backup.exportVolume)
        assertTrue(vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)!!.text.contains("空间不够"))
        vm.exportLibrary(usbVolume)
        advanceUntilIdle()
        coVerify(exactly = 1) { backup.export(any()) }
    }

    @Test
    fun `导出成功将新文件列进备份列表`() = runTest(testDispatcher) {
        val before = entry("20261008-0800")
        val after = entry("20261009-1930")
        coEvery { backup.scan() } returnsMany listOf(
            LibraryBackup.Scan(usbVolume, listOf(before)),
            LibraryBackup.Scan(usbVolume, listOf(after, before))
        )
        coEvery {
            backup.export(usbVolume)
        } returns LibraryBackup.Export.Saved(usbVolume, "20261009-1930", 876, 42)

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.backup.busy)
        assertEquals(2, s.backup.entries.size)
        assertEquals(
            SettingsNotice(
                "已导出 876 部、42 条进度到「U 盘」（2026-10-09 19:30）",
                SettingsNotice.Section.BACKUP
            ),
            s.noticeFor(SettingsNotice.Section.BACKUP)
        )
    }

    @Test
    fun `导出进行中重复按键只写一次`() = runTest(testDispatcher) {
        coEvery { backup.export(usbVolume) } coAnswers {
            delay(1_000)
            LibraryBackup.Export.Failed(LibraryBackup.Failure.IO_ERROR)
        }

        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, emptyList())
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        vm.exportLibrary()
        advanceTimeBy(500)
        vm.exportLibrary()
        advanceUntilIdle()

        coVerify(exactly = 1) { backup.export(usbVolume) }
    }

    @Test
    fun `缺权限时导出把授权入口摆出来`() = runTest(testDispatcher) {
        coEvery { backup.export(usbVolume) } returns LibraryBackup.Export.NeedsPermission

        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, emptyList())
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.backup.permissionNeeded)
        assertFalse(vm.uiState.value.backup.busy)
        assertEquals(SettingsNotice.Section.BACKUP, vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)?.section)
    }

    @Test
    fun `没插 U 盘的失败说法要指向下一步动作`() = runTest(testDispatcher) {
        coEvery {
            backup.export(usbVolume)
        } returns LibraryBackup.Export.Failed(LibraryBackup.Failure.NO_TARGET)

        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, emptyList())
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.exportLibrary()
        advanceUntilIdle()

        assertEquals(
            "没找到能写入的位置，插好 U 盘再试一次",
            vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)?.text
        )
    }

    @Test
    fun `第一下只把要换的那份摆清楚，不换库`() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(picked)
        vm.requestRestore()

        assertTrue(vm.uiState.value.backup.armed)
        assertFalse(vm.uiState.value.backup.staged)
        coVerify(exactly = 0) { backup.stageRestore(any(), any()) }
    }

    @Test
    fun `三十秒不按第二下自动作废`() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(picked)
        vm.requestRestore()
        assertTrue(vm.uiState.value.backup.armed)

        // 这里不能用 advanceUntilIdle：它会把虚拟时间一路推到延迟之后，正好把要验的窗口跨掉
        advanceTimeBy(SettingsViewModel.RESTORE_CONFIRM_WINDOW_MS - 1)
        assertTrue(vm.uiState.value.backup.armed)
        advanceTimeBy(2)
        assertFalse(vm.uiState.value.backup.armed)
    }

    @Test
    fun `第二下才排恢复并把选中清掉`() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))
        coEvery {
            backup.stageRestore(picked, any())
        } coAnswers {
            restoreStatus.value = LibraryBackup.RestoreStatus(stamp = picked.stamp)
            LibraryBackup.Restore.Staged(liveCount = 876, progressCount = 42, retagged = 17)
        }

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(picked)
        vm.requestRestore()
        vm.requestRestore()
        advanceUntilIdle()

        val b = vm.uiState.value.backup
        assertTrue(b.staged)
        assertFalse(b.armed)
        assertEquals(null, b.selected)
        assertEquals(
            "已排好，重启后这台机器就是这 876 部（17 条进度已改到本机名下）",
            vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)?.text
        )
    }

    @Test
    fun `一条进度都没改时不把改数写进提示`() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))
        coEvery {
            backup.stageRestore(picked, any())
        } returns LibraryBackup.Restore.Staged(liveCount = 876, progressCount = 0, retagged = 0)

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(picked)
        vm.requestRestore()
        vm.requestRestore()
        advanceUntilIdle()

        assertEquals(
            "已排好，重启后这台机器就是这 876 部",
            vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)?.text
        )
    }

    @Test
    fun `校验被拦下时选中作废，不会留下半个恢复队列`() = runTest(testDispatcher) {
        val picked = entry(verdict = RestoreVerdict.SCHEMA_MISMATCH)
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))
        coEvery {
            backup.stageRestore(picked, any())
        } returns LibraryBackup.Restore.Blocked(RestoreVerdict.SCHEMA_MISMATCH)

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(picked)
        vm.requestRestore()
        vm.requestRestore()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.backup.staged)
        assertEquals(null, vm.uiState.value.backup.selected)
        assertEquals(
            "这份备份和当前版本对不上（不是同一个 App，或版本太老），换不了",
            vm.uiState.value.noticeFor(SettingsNotice.Section.BACKUP)?.text
        )
    }

    @Test
    fun `没挑备份时按恢复什么都不做`() = runTest(testDispatcher) {
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.requestRestore()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.backup.armed)
        assertFalse(vm.uiState.value.backup.staged)
        coVerify(exactly = 0) { backup.stageRestore(any(), any()) }
    }

    @Test
    fun `换一份备份把上一次的确认作废`() = runTest(testDispatcher) {
        val old = entry("20261008-0800")
        val fresh = entry("20261009-1930")
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(fresh, old))

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        vm.selectBackup(old)
        vm.requestRestore()
        assertTrue(vm.uiState.value.backup.armed)

        vm.selectBackup(fresh)
        assertEquals(fresh, vm.uiState.value.backup.selected)
        assertFalse(vm.uiState.value.backup.armed)

        // 作废必须是真作废：原来那份的倒计时不能再把新挑的份 arm 上或作出任何解释
        advanceTimeBy(SettingsViewModel.RESTORE_CONFIRM_WINDOW_MS + 5)
        assertFalse(vm.uiState.value.backup.armed)
        assertEquals(fresh, vm.uiState.value.backup.selected)
    }

    @Test
    fun failedRefreshKeepsEachLastSuccessfulValue() = runTest(testDispatcher) {
        coEvery { repo.countReviewPending() } returns Result.success(7)
        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()
        val failure = Result.failure<Nothing>(Exception("offline"))
        coEvery { repo.getSourceSites() } returns failure
        coEvery { repo.getFinishedWatch() } returns failure
        coEvery { repo.getStorageStats() } returns failure
        coEvery { repo.countReviewPending() } returns failure
        vm.loadAll()
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(sites, s.sources)
        assertEquals(finished, s.finished)
        assertEquals(1024L, s.storage.imageCacheBytes)
        assertEquals(7, s.reviewPending)
    }

    @Test
    fun slowSourceReadDoesNotDelayFinishedOrPending() = runTest(testDispatcher) {
        coEvery { repo.getSourceSites() } coAnswers { delay(1000); Result.success(sites) }
        coEvery { repo.countReviewPending() } returns Result.success(4)
        val vm = SettingsViewModel(repo, backup, noticed)
        advanceTimeBy(1)
        assertEquals(4, vm.uiState.value.reviewPending)
        assertEquals(finished, vm.uiState.value.finished)
        advanceUntilIdle()
    }

    @Test
    fun oldCountCannotUndoMoreRecentReviewRefresh() = runTest(testDispatcher) {
        coEvery { repo.countReviewPending() } coAnswers { delay(1000); Result.success(5) }
        val vm = SettingsViewModel(repo, backup, noticed)
        advanceTimeBy(1)
        coEvery { repo.countReviewPending() } returns Result.success(2)
        vm.refreshReviewPending()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.reviewPending)
    }

    @Test
    fun unavailableIsDifferentFromZeroAndRetryOnlyReadsOneSection() = runTest(testDispatcher) {
        coEvery { repo.countReviewPending() } returns Result.failure(Exception("offline"))
        coEvery { repo.getSourceSites() } returns Result.failure(Exception("offline"))
        coEvery { repo.getFinishedWatch() } returns Result.success(emptyList())
        coEvery { repo.getStorageStats() } returns Result.failure(Exception("offline"))
        val vm = SettingsViewModel(repo, backup, noticed)
        assertEquals(SectionRead.LOADING, vm.uiState.value.pendingRead)
        advanceUntilIdle()
        val s = vm.uiState.value
        assertEquals(SectionRead.FAILED, s.sourceRead)
        assertEquals(SectionRead.FAILED, s.storageRead)
        assertEquals(SectionRead.READY, s.finishedRead)
        assertEquals("读取失败", s.pendingSummary)
        coEvery { repo.countReviewPending() } returns Result.success(0)
        vm.refreshReviewPending()
        advanceUntilIdle()
        assertEquals("无待查", vm.uiState.value.pendingSummary)
        coEvery { repo.countReviewPending() } returns Result.failure(Exception("offline"))
        vm.refreshReviewPending()
        assertEquals(SectionRead.REFRESHING, vm.uiState.value.pendingRead)
        advanceUntilIdle()
        assertEquals(SectionRead.STALE, vm.uiState.value.pendingRead)
        assertFalse(vm.uiState.value.pendingSummary.contains("无待查"))
        coVerify(exactly = 1) { repo.getSourceSites() }
        coVerify(exactly = 1) { repo.getFinishedWatch() }
        coVerify(exactly = 1) { repo.getStorageStats() }
        stubLoad()
        vm.retrySources()
        vm.retrySources()
        advanceUntilIdle()
        assertEquals(sites, vm.uiState.value.sources)
        coVerify(exactly = 2) { repo.getSourceSites() }
        assertEquals(SectionRead.FAILED, vm.uiState.value.storageRead)
    }

    @Test
    fun failedStatsAfterCacheClearAreMarkedStaleUntilRetry() = runTest(testDispatcher) {
        val vm = SettingsViewModel(repo, backup, noticed)
        advanceUntilIdle()
        coEvery { repo.clearImageCache() } returns Result.success(Unit)
        coEvery { repo.getStorageStats() } returns Result.failure(Exception("disk"))
        vm.clearImageCache()
        advanceUntilIdle()
        assertEquals(SectionRead.STALE, vm.uiState.value.storageRead)
        assertEquals(1024L, vm.uiState.value.storage.imageCacheBytes)
        coEvery { repo.getStorageStats() } returns Result.success(StorageDto())
        vm.retryStorage()
        advanceUntilIdle()
        assertEquals(SectionRead.READY, vm.uiState.value.storageRead)
        assertEquals(0L, vm.uiState.value.storage.imageCacheBytes)
        coVerify(exactly = 1) { repo.clearImageCache() }
    }
}
