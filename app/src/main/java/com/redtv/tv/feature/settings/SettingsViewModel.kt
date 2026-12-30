package com.redtv.tv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.LibraryBackup
import com.redtv.tv.core.data.LibraryBackupGate
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.StorageDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 一次性反馈。section 决定这句话贴在哪个板块下面——谁按出来的话就还给谁，
 * 统一沉到页尾等于让老人为了看一句结果再翻半页。
 */
data class SettingsNotice(val text: String, val section: Section) {
    enum class Section { SOURCE, STORAGE, BACKUP }
}

/**
 * 片库备份这一组的界面状态。
 *
 * selected 是"这一份被挑中了，等待二次确认"，staged 是"已经排好，重启就换库"——
 * 两者都不是一句会自己消失的提示：换片库不可逆，界面必须一直把状态摆在屏幕上。
 */
data class BackupUiState(
    val scanning: Boolean = false,
    val operation: BackupOperation? = null,
    val cancelling: Boolean = false,
    val restoreWriting: Boolean = false,
    val retryRestore: Boolean = false,
    val scanFailed: Boolean = false,
    val permissionNeeded: Boolean = false,
    val authorizing: Boolean = false,
    val exportProblem: String? = null,
    val exportVolume: LibraryBackup.Volume? = null,
    val entries: List<LibraryBackup.Entry> = emptyList(),
    val selected: LibraryBackup.Entry? = null,
    val armed: Boolean = false,
    val restore: LibraryBackup.RestoreStatus = LibraryBackup.RestoreStatus(),
    /**
     * 片库坏过一次、已用出厂片库重建，用户还没处置：这一组把首页那条横幅原文摆在这里，
     * 再给一个认领按钮。文字直接取自横幅本身（同一个来源），不在这儿另编一套说法——
     * 两处措辞一旦分叉，老人看到的"残骸留在哪儿"就对不上取证。
     */
    val recoveryNotice: String? = null
) {
    val busy: Boolean get() = operation != null || cancelling
    val staged: Boolean get() = restore.stamp != null && operation != BackupOperation.RESTORE
}

enum class BackupOperation { EXPORT, RESTORE }

data class SettingsUiState(
    val sourceRead: SectionRead = SectionRead.LOADING,
    val finishedRead: SectionRead = SectionRead.LOADING,
    val storageRead: SectionRead = SectionRead.LOADING,
    val pendingRead: SectionRead = SectionRead.LOADING,
    val sources: List<SourceSiteDto> = emptyList(),
    val finished: List<ProgressItemDto> = emptyList(),
    val storage: StorageDto = StorageDto(),
    val reviewPending: Int = 0,
    val backup: BackupUiState = BackupUiState(),
    val notices: Map<SettingsNotice.Section, SettingsNotice> = emptyMap()
) {
    val isLoading: Boolean get() = sourceRead == SectionRead.LOADING && finishedRead == SectionRead.LOADING &&
        storageRead == SectionRead.LOADING && pendingRead == SectionRead.LOADING

    fun noticeFor(section: SettingsNotice.Section): SettingsNotice? = notices[section]

    fun withNotice(notice: SettingsNotice): SettingsUiState =
        copy(notices = notices + (notice.section to notice))

    val pendingSummary: String
        get() = if (pendingRead == SectionRead.READY && reviewPending == 0) "无待查"
        else pendingRead.summary("待查 $reviewPending 部")
}

class SettingsViewModel(
    private val repository: LocalRepository,
    private val backup: LibraryBackup,
    private val noticed: AppNoticer
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    /** 恢复二次确认的倒计时：30 秒没按第二下就作废 */
    private var confirmJob: Job? = null
    private var restoreRequest: LibraryBackup.RestoreRequest? = null
    private var sourceJob: Job? = null
    private var finishedJob: Job? = null
    private var storageJob: Job? = null
    private var pendingJob: Job? = null
    private var observedReview: StateFlow<ReviewUiState>? = null
    private var reviewJob: Job? = null
    private var permissionTarget: LibraryBackup.Volume? = null

    init {
        // 左列那一格"片库重建待处置"的角标不能等 loadBackup()：这一组恰恰要靠角标才找得到，
        // 等进了组才亮，等于让老人在"该去哪儿处置"面前先摸一次黑。流的值开机就定好了，读它不碰磁盘。
        _uiState.update {
            it.copy(backup = it.backup.copy(
                recoveryNotice = noticed.libraryRecoveryNotice.value,
                restore = backup.restoreStatus.value
            ))
        }
        // 读取启动换库的独立结果。离开页面再进来、或暂存任务晚于页面生命周期结束都能同步。
        viewModelScope.launch {
            backup.restoreStatus.collect { value ->
                _uiState.update { it.copy(backup = it.backup.copy(restore = value)) }
            }
        }
        loadAll()
    }

    fun loadAll() {
        // 首次订阅生命周期通常紧跟着 init，每区复用自己的在途请求。
        retrySources()
        retryFinished()
        retryStorage()
        if (pendingJob?.isActive != true) refreshReviewPending()
    }

    fun retrySources() {
        if (sourceJob?.isActive == true) return
        _uiState.update { it.copy(sourceRead = it.sourceRead.start()) }
        sourceJob = viewModelScope.launch {
            val sources = repository.getSourceSites().getOrNull()
            _uiState.update {
                if (sources == null) it.copy(sourceRead = it.sourceRead.failure())
                else it.copy(sources = sources, sourceRead = SectionRead.READY)
            }
        }
    }

    fun retryFinished() {
        if (finishedJob?.isActive == true) return
        _uiState.update { it.copy(finishedRead = it.finishedRead.start()) }
        finishedJob = viewModelScope.launch {
            val finished = repository.getFinishedWatch().getOrNull()
            _uiState.update {
                if (finished == null) it.copy(finishedRead = it.finishedRead.failure())
                else it.copy(finished = finished, finishedRead = SectionRead.READY)
            }
        }
    }

    fun retryStorage() {
        if (storageJob?.isActive == true) return
        _uiState.update { it.copy(storageRead = it.storageRead.start()) }
        storageJob = viewModelScope.launch {
            val stats = repository.getStorageStats().getOrNull()
            _uiState.update {
                if (stats == null) it.copy(storageRead = it.storageRead.failure())
                else it.copy(storage = stats, storageRead = SectionRead.READY)
            }
        }
    }

    fun clearImageCache() {
        viewModelScope.launch {
            val cleared = repository.clearImageCache().isSuccess
            // 清理前发起的旧统计不能覆盖清理后的读数。
            storageJob?.cancel()
            retryStorage()
            _uiState.update {
                it.withNotice(
                    SettingsNotice(
                        if (cleared) "图片缓存已清理，海报会在下次浏览时重新加载"
                        else "图片缓存清理失败，请稍后重试",
                        SettingsNotice.Section.STORAGE
                    )
                )
            }
        }
    }

    fun clearNotice(notice: SettingsNotice) {
        _uiState.update {
            if (it.noticeFor(notice.section) == notice) it.copy(notices = it.notices - notice.section) else it
        }
    }

    // 首次进入复查才订阅。离开右栏后，晚到的写入仍由设置页接收，再进入不会重复收集。
    internal fun observeReview(states: StateFlow<ReviewUiState>) {
        if (observedReview === states) return
        reviewJob?.cancel()
        observedReview = states
        reviewJob = viewModelScope.launch {
            states.map { it.dataVersion }.distinctUntilChanged().collect {
                if (it > 0) refreshReviewPending()
            }
        }
    }

    /**
     * 右栏的采集复查面板改过库（清退 / 推游标）之后只重读「待查几部」这一个数。
     *
     * 不走 [loadAll]：接口列表、已看完、存储三块跟这次改动无关，全量重读等于让屏幕闪一下；
     * 读失败时保留屏幕上的原值——把数抹成 0 会让人以为已经退完了。
     */
    fun refreshReviewPending() {
        pendingJob?.cancel()
        _uiState.update { it.copy(pendingRead = it.pendingRead.start()) }
        pendingJob = viewModelScope.launch {
            val count = repository.countReviewPending().getOrNull()
            _uiState.update {
                if (count == null) it.copy(pendingRead = it.pendingRead.failure())
                else it.copy(reviewPending = count, pendingRead = SectionRead.READY)
            }
        }
    }

    // ---- 片库备份 ----

    /** 手动扫描和导出后的刷新使用同一份清单核对选择，旧确认不能跨清单生效。 */
    private suspend fun <T> backupAttempt(fallback: T, action: suspend () -> T): T = try {
        action()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        fallback
    }

    private fun BackupUiState.afterScan(scan: LibraryBackup.Scan?): BackupUiState {
        if (scan == null) return copy(
            scanning = false, scanFailed = true, armed = false, exportVolume = null,
            exportProblem = "备份列表未刷新，请重新扫描存储设备"
        )
        return copy(
            scanning = false, scanFailed = false,
            retryRestore = retryRestore && selected != null && selected in scan.entries,
            armed = false,
            selected = selected?.takeIf(scan.entries::contains),
            exportVolume = scan.exportVolume,
            exportProblem = scan.exportFailure?.let(::exportFailureText)
                ?: if (scan.exportVolume == null) exportFailureText(LibraryBackup.Failure.NO_TARGET) else null,
            entries = scan.entries
        )
    }

    /**
     * 忙/扫描标记必须在按键当场就写进状态，不能等协程真正跑起来才写：
     * 遥控器连按两下都在同一个主线程回合里，标记晚一步到，两次导出就都过了闸门。
     */
    fun loadBackup() {
        val state = _uiState.value.backup
        if (state.busy || state.scanning || state.authorizing) return
        confirmJob?.cancel()
        _uiState.update {
            it.copy(
                backup = it.backup.copy(
                    scanning = true, armed = false,
                    permissionNeeded = backup.needsRuntimePermission() && !backup.hasStoragePermission()
                )
            )
        }
        viewModelScope.launch {
            val scan = backupAttempt(null) { backup.scan() }
            _uiState.update { it.copy(backup = it.backup.afterScan(scan)) }
        }
    }

    /**
     * 用户认领了这次片库重建：横幅当场收掉，采集解禁。
     * 判"我已经知道"的依据是这一行按过，不是开机日志里那句 Log——老人不会去看 logcat，
     * 而这条账一直挂着也只是让首页多一条他划不掉的横幅，越挂越容易被当成背景噪声忽略掉。
     */
    fun acknowledgeRecovery() {
        noticed.acknowledgeLibraryRecovery()
        _uiState.update {
            it.copy(backup = it.backup.copy(recoveryNotice = null)).withNotice(
                SettingsNotice("已确认这次片库重建，自动采集恢复", SettingsNotice.Section.BACKUP)
            )
        }
    }

    /** 仅浏览与明确指定卷的导出共用系统权限对话框。只在本次请求存活期间保留目标。 */
    fun requestBrowsePermission(): Boolean {
        val state = _uiState.value.backup
        if (!state.permissionNeeded || state.busy || state.scanning || state.authorizing) return false
        permissionTarget = null
        _uiState.update { it.copy(backup = it.backup.copy(authorizing = true, armed = false)) }
        return true
    }

    fun onStoragePermissionResult(granted: Boolean) {
        val target = permissionTarget
        permissionTarget = null
        val missing = backup.needsRuntimePermission() && !backup.hasStoragePermission()
        _uiState.update {
            it.copy(backup = it.backup.copy(permissionNeeded = missing, authorizing = false))
        }
        if (!granted || missing) return
        if (target == null) loadBackup() else exportLibrary(target)
    }

    /** 返回 true 表示需要启动系统授权。没看到目标时不排队，旧界面的点击不能写到新卷。 */
    fun exportLibrary(shown: LibraryBackup.Volume? = _uiState.value.backup.exportVolume): Boolean {
        val state = _uiState.value.backup
        if (shown == null || state.exportVolume != shown || state.exportProblem != null ||
            state.busy || state.scanning || state.authorizing
        ) return false
        confirmJob?.cancel()
        if (state.permissionNeeded) {
            permissionTarget = shown
            _uiState.update { it.copy(backup = it.backup.copy(authorizing = true, armed = false)) }
            return true
        }
        _uiState.update { it.copy(backup = it.backup.copy(operation = BackupOperation.EXPORT, armed = false)) }
        viewModelScope.launch {
            val outcome = backupAttempt<LibraryBackup.Export>(LibraryBackup.Export.Failed(LibraryBackup.Failure.IO_ERROR)) {
                backup.export(shown)
            }
            val message = when (outcome) {
                LibraryBackup.Export.NeedsPermission -> "请先授权，再确认导出位置"
                is LibraryBackup.Export.Failed -> exportFailureText(outcome.reason)
                is LibraryBackup.Export.Saved ->
                    "已导出 ${outcome.liveCount} 部、${outcome.progressCount} 条进度到" +
                        "「${outcome.volume.label}」（${LibraryBackupGate.readableStamp(outcome.stamp)}）"
            }
            // 拔盘、盘满时重新推荐，但这次授权到此结束。
            val rescan = outcome is LibraryBackup.Export.Saved ||
                outcome is LibraryBackup.Export.Failed &&
                (outcome.reason == LibraryBackup.Failure.NO_TARGET || outcome.reason is LibraryBackup.Failure.NO_SPACE)
            val scan = if (rescan) backupAttempt(null) { backup.scan() } else null
            _uiState.update {
                val next = if (rescan) it.backup.afterScan(scan) else it.backup
                it.copy(
                    backup = next.copy(operation = null, permissionNeeded = outcome is LibraryBackup.Export.NeedsPermission)
                ).withNotice(SettingsNotice(message, SettingsNotice.Section.BACKUP))
            }
        }
        return false
    }

    /** 挑一份待恢复的备份。换一份就把上一次的二次确认作废 */
    fun selectBackup(entry: LibraryBackup.Entry) {
        val state = _uiState.value.backup
        if (state.busy || state.scanning || state.authorizing || state.scanFailed) return
        confirmJob?.cancel()
        _uiState.update {
            it.copy(backup = it.backup.copy(selected = entry, armed = false, retryRestore = false))
        }
    }

    fun cancelRestoreSelection() {
        val state = _uiState.value.backup
        if (state.operation == BackupOperation.RESTORE) {
            if (restoreRequest?.cancel() == true) {
                _uiState.update { it.copy(backup = it.backup.copy(cancelling = true)) }
            }
            return
        }
        if (state.busy) return
        confirmJob?.cancel()
        _uiState.update {
            it.copy(backup = it.backup.copy(selected = null, armed = false, retryRestore = false))
        }
    }

    /**
     * 两段式确认（和采后复查同一套路）：第一下只把"要换哪一份"摆清楚并arm上，
     * 第二下才真的排恢复——换片库是不可逆的，一键到位迟早会有一次按错。
     */
    fun requestRestore() {
        val state = _uiState.value.backup
        if (state.busy || state.scanning || state.authorizing || state.scanFailed) return
        val entry = state.selected ?: return
        if (!state.armed) {
            _uiState.update { it.copy(backup = it.backup.copy(armed = true)) }
            confirmJob?.cancel()
            confirmJob = viewModelScope.launch {
                delay(RESTORE_CONFIRM_WINDOW_MS)
                _uiState.update { it.copy(backup = it.backup.copy(armed = false)) }
            }
            return
        }
        confirmJob?.cancel()
        // 替换尚未结束前，不能从旧提示重启应用。
        val request = LibraryBackup.RestoreRequest {
            _uiState.update { it.copy(backup = it.backup.copy(restoreWriting = true)) }
        }
        restoreRequest = request
        _uiState.update {
            it.copy(
                backup = it.backup.copy(operation = BackupOperation.RESTORE, armed = false, retryRestore = false),
                notices = it.notices - SettingsNotice.Section.BACKUP
            )
        }
        viewModelScope.launch {
            val outcome = backupAttempt<LibraryBackup.Restore>(LibraryBackup.Restore.NotScheduled) {
                backup.stageRestore(entry, request)
            }
            restoreRequest = null
            val retry = entry.verdict == LibraryBackupGate.RestoreVerdict.OK &&
                (outcome == LibraryBackup.Restore.NotScheduled ||
                    outcome is LibraryBackup.Restore.Blocked && outcome.verdict == LibraryBackupGate.RestoreVerdict.NOT_READABLE)
            val message = when (outcome) {
                LibraryBackup.Restore.Cancelled -> "已取消本次恢复，未更换片库"
                LibraryBackup.Restore.NotScheduled -> "未安排本次恢复，请检查本机存储空间后重试"
                is LibraryBackup.Restore.Blocked -> blockedText(outcome.verdict)
                is LibraryBackup.Restore.Staged ->
                    "已排好，重启后这台机器就是这 ${outcome.liveCount} 部" +
                        (if (outcome.retagged > 0) "（${outcome.retagged} 条进度已改到本机名下）" else "")
            }
            // stageRestore 开始时会撤销上次暂存。失败时必须同步撤掉旧的重启提示。
            _uiState.update {
                it.copy(
                    backup = it.backup.copy(
                        operation = null, cancelling = false, restoreWriting = false,
                        selected = entry.takeIf { retry }, retryRestore = retry, restore = backup.restoreStatus.value
                    )
                ).withNotice(SettingsNotice(message, SettingsNotice.Section.BACKUP))
            }
        }
    }

    fun canRestart(stamp: String): Boolean {
        val state = _uiState.value.backup
        return !state.busy && !state.authorizing && state.restore.stamp == stamp &&
            backup.restoreStatus.value.stamp == stamp
    }

    fun cancelRestore(stamp: String) {
        // 取消只动私有暂存，可以和导出并行，但不能撤销另一个刚替换的目标。
        val state = _uiState.value.backup
        if (state.cancelling || !state.staged || state.restore.stamp != stamp ||
            backup.restoreStatus.value.stamp != stamp
        ) return
        confirmJob?.cancel()
        _uiState.update {
            it.copy(backup = it.backup.copy(cancelling = true, armed = false, selected = null))
        }
        viewModelScope.launch {
            val cancelled = backupAttempt(false) { backup.cancelPendingRestore(stamp) }
            _uiState.update {
                it.copy(
                    backup = it.backup.copy(cancelling = false, restore = backup.restoreStatus.value)
                ).withNotice(
                    SettingsNotice(
                        if (cancelled) "已取消恢复，继续使用本机片库" else "取消未确认，请查看当前恢复状态",
                        SettingsNotice.Section.BACKUP
                    )
                )
            }
        }
    }

    private fun exportFailureText(reason: LibraryBackup.Failure): String = when (reason) {
        LibraryBackup.Failure.NO_TARGET -> "没找到能写入的位置，插好 U 盘再试一次"
        LibraryBackup.Failure.LIBRARY_NOT_READY -> "片库还没准备好，稍等片刻再试一次"
        LibraryBackup.Failure.IO_ERROR -> "导出失败，请检查存储设备后重试"
        is LibraryBackup.Failure.NO_SPACE ->
            "所选位置空间不够，需要约 ${megabytes(reason.requiredBytes)}MB，" +
                "当前只剩 ${megabytes(reason.availableBytes)}MB，清理后再试一次"
    }

    /** 字节转 MB 向上取整：差 1KB 也要显示 1MB，别让老人看到"需要 0MB" */
    private fun megabytes(bytes: Long): Long = (bytes + 1024 * 1024 - 1) / (1024 * 1024)

    private fun blockedText(verdict: LibraryBackupGate.RestoreVerdict): String = when (verdict) {
        LibraryBackupGate.RestoreVerdict.NO_FILE -> "那一份备份刚刚不在了，重新列出再看一次"
        LibraryBackupGate.RestoreVerdict.NOT_READABLE -> "读不到那一份备份，换一个 U 盘再试"
        LibraryBackupGate.RestoreVerdict.NOT_SQLITE -> "那个文件不是本片库备份，已跳过"
        LibraryBackupGate.RestoreVerdict.CORRUPT -> "这份备份文件内部已经损坏，不敢拿来覆盖本机片库"
        LibraryBackupGate.RestoreVerdict.SCHEMA_MISMATCH ->
            "这份备份和当前版本对不上（不是同一个 App，或版本太老），换不了"

        LibraryBackupGate.RestoreVerdict.OK -> "可以恢复"
    }

    companion object {
        /** 二次确认的有效期：过了就退回"先挑一份"，不让老人回来补按一下就换库 */
        const val RESTORE_CONFIRM_WINDOW_MS = 30_000L

        fun factory(container: AppContainer) = viewModelFactory {
            initializer {
                SettingsViewModel(container.repository, container.backup, container.noticed)
            }
        }
    }
}
