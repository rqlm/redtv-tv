package com.redtv.tv.feature.settings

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
        every { backup.hasPendingRestore() } returns false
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
        coVerify(exactly = 0) { backup.stageRestore(any()) }
    }

    @Test
    fun slowInitialScanCannotOverwriteTheListAfterExport() = runTest(testDispatcher) {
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
        coEvery { backup.export() } returns LibraryBackup.Export.Saved(usbVolume, fresh.stamp, 2, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceTimeBy(1)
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
        coEvery { backup.export() } returns LibraryBackup.Export.Saved(usbVolume, fresh.stamp, 2, 0)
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
        coVerify(exactly = 0) { backup.stageRestore(any()) }
    }

    @Test
    fun rejectedReplacementRemovesPreviousRestartPrompt() = runTest(testDispatcher) {
        every { backup.hasPendingRestore() } returns true
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.backup.staged)
        coEvery { backup.stageRestore(any()) } coAnswers {
            every { backup.hasPendingRestore() } returns false
            LibraryBackup.Restore.Blocked(RestoreVerdict.NOT_READABLE)
        }
        vm.selectBackup(entry())
        repeat(2) { vm.requestRestore() }
        assertFalse("替换期间不能提示用户立刻重启", vm.uiState.value.backup.staged)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.staged)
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
        assertEquals(SettingsNotice.Section.STORAGE, state.notice?.section)
        assertTrue(state.notice!!.text.contains("失败"))
    }

    @Test
    fun repeatedConfirmCannotRearmOrChangeTargetWhileRestoring() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.stageRestore(picked) } returns LibraryBackup.Restore.Staged(2, 0, 0)
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.selectBackup(picked)
        repeat(3) { vm.requestRestore() }
        assertTrue(vm.uiState.value.backup.busy)
        assertFalse(vm.uiState.value.backup.armed)
        vm.selectBackup(picked.copy(liveCount = 18))
        assertEquals(picked, vm.uiState.value.backup.selected)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.backup.armed)
        coVerify(exactly = 1) { backup.stageRestore(picked) }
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
        assertEquals(SettingsNotice.Section.STORAGE, s.notice?.section)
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
        assertTrue(vm.uiState.value.notice != null)

        vm.clearNotice()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(null, vm.uiState.value.notice)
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
        every { backup.hasPendingRestore() } returns true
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
    fun `批下授权后不再催授权并把刚才那次导出补上`() = runTest(testDispatcher) {
        every { backup.needsRuntimePermission() } returns true
        every { backup.hasStoragePermission() } returns false
        coEvery {
            backup.export()
        } returns LibraryBackup.Export.Saved(usbVolume, "20261009-1930", 876, 42)

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.loadBackup()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.backup.permissionNeeded)

        every { backup.hasStoragePermission() } returns true
        vm.onStoragePermissionResult(granted = true)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.backup.permissionNeeded)
        assertFalse(s.backup.busy)
        assertEquals(
            SettingsNotice(
                "已导出 876 部、42 条进度到「U 盘」（2026-10-09 19:30）",
                SettingsNotice.Section.BACKUP
            ),
            s.notice
        )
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
        coVerify(exactly = 0) { backup.export() }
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
            backup.export()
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
            s.notice
        )
    }

    @Test
    fun `导出进行中重复按键只写一次`() = runTest(testDispatcher) {
        coEvery { backup.export() } coAnswers {
            delay(1_000)
            LibraryBackup.Export.Failed(LibraryBackup.Failure.IO_ERROR)
        }

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.exportLibrary()
        vm.exportLibrary()
        advanceTimeBy(500)
        vm.exportLibrary()
        advanceUntilIdle()

        coVerify(exactly = 1) { backup.export() }
    }

    @Test
    fun `缺权限时导出把授权入口摆出来`() = runTest(testDispatcher) {
        coEvery { backup.export() } returns LibraryBackup.Export.NeedsPermission

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.exportLibrary()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.backup.permissionNeeded)
        assertFalse(vm.uiState.value.backup.busy)
        assertEquals(SettingsNotice.Section.BACKUP, vm.uiState.value.notice?.section)
    }

    @Test
    fun `没插 U 盘的失败说法要指向下一步动作`() = runTest(testDispatcher) {
        coEvery {
            backup.export()
        } returns LibraryBackup.Export.Failed(LibraryBackup.Failure.NO_TARGET)

        val vm = SettingsViewModel(repo, backup, noticed)
        vm.exportLibrary()
        advanceUntilIdle()

        assertEquals(
            "没找到能写入的位置，插好 U 盘再试一次",
            vm.uiState.value.notice?.text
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
        coVerify(exactly = 0) { backup.stageRestore(any()) }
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
            backup.stageRestore(picked)
        } returns LibraryBackup.Restore.Staged(liveCount = 876, progressCount = 42, retagged = 17)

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
            vm.uiState.value.notice?.text
        )
    }

    @Test
    fun `一条进度都没改时不把改数写进提示`() = runTest(testDispatcher) {
        val picked = entry()
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))
        coEvery {
            backup.stageRestore(picked)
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
            vm.uiState.value.notice?.text
        )
    }

    @Test
    fun `校验被拦下时选中作废，不会留下半个恢复队列`() = runTest(testDispatcher) {
        val picked = entry(verdict = RestoreVerdict.SCHEMA_MISMATCH)
        coEvery { backup.scan() } returns LibraryBackup.Scan(usbVolume, listOf(picked))
        coEvery {
            backup.stageRestore(picked)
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
            vm.uiState.value.notice?.text
        )
    }

    @Test
    fun `没挑备份时按恢复什么都不做`() = runTest(testDispatcher) {
        val vm = SettingsViewModel(repo, backup, noticed)
        vm.requestRestore()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.backup.armed)
        assertFalse(vm.uiState.value.backup.staged)
        coVerify(exactly = 0) { backup.stageRestore(any()) }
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
}
