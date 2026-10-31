package com.redtv.tv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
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
    val busy: Boolean = false,
    val permissionNeeded: Boolean = false,
    val exportVolume: LibraryBackup.Volume? = null,
    val entries: List<LibraryBackup.Entry> = emptyList(),
    val selected: LibraryBackup.Entry? = null,
    val armed: Boolean = false,
    val staged: Boolean = false,
    /**
     * 片库坏过一次、已用出厂片库重建，用户还没处置：这一组把首页那条横幅原文摆在这里，
     * 再给一个认领按钮。文字直接取自横幅本身（同一个来源），不在这儿另编一套说法——
     * 两处措辞一旦分叉，老人看到的"残骸留在哪儿"就对不上取证。
     */
    val recoveryNotice: String? = null
)

data class SettingsUiState(
    val isLoading: Boolean = true,
    val sources: List<SourceSiteDto> = emptyList(),
    val finished: List<ProgressItemDto> = emptyList(),
    val storage: StorageDto = StorageDto(),
    val reviewPending: Int = 0,
    val sourceName: String = "",
    val sourceUrl: String = "",
    val backup: BackupUiState = BackupUiState(),
    val notice: SettingsNotice? = null
)

class SettingsViewModel(
    private val repository: LocalRepository,
    private val backup: LibraryBackup
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    /** 恢复二次确认的倒计时：30 秒没按第二下就作废 */
    private var confirmJob: Job? = null

    init {
        // 左列那一格"片库重建待处置"的角标不能等 loadBackup()：这一组恰恰要靠角标才找得到，
        // 等进了组才亮，等于让老人在"该去哪儿处置"面前先摸一次黑。流的值开机就定好了，读它不碰磁盘。
        _uiState.update {
            it.copy(backup = it.backup.copy(recoveryNotice = ServiceLocator.libraryRecoveryNotice.value))
        }
        loadAll()
    }

    fun loadAll() {
        viewModelScope.launch {
            val sources = repository.getSourceSites().getOrNull() ?: emptyList()
            val finished = repository.getFinishedWatch().getOrNull() ?: emptyList()
            val storage = repository.getStorageStats().getOrNull() ?: StorageDto()
            val reviewPending = repository.countReviewPending().getOrNull() ?: 0
            _uiState.update {
                it.copy(
                    isLoading = false,
                    sources = sources,
                    finished = finished,
                    storage = storage,
                    reviewPending = reviewPending
                )
            }
        }
    }

    fun onSourceNameChange(value: String) {
        _uiState.update { it.copy(sourceName = value) }
    }

    fun onSourceUrlChange(value: String) {
        _uiState.update { it.copy(sourceUrl = value) }
    }

    /**
     * 保存即止，不触发采集。成功回调 onSaved 让填写页自己退场——
     * 留在原地只会让老人以为没保存上，再填一遍同样的地址。
     */
    fun addSource(onSaved: () -> Unit = {}) {
        val name = _uiState.value.sourceName
        val url = _uiState.value.sourceUrl
        viewModelScope.launch {
            val error = repository.addSourceSite(name, url)
            if (error != null) {
                _uiState.update { it.copy(notice = SettingsNotice(error, SettingsNotice.Section.SOURCE)) }
                return@launch
            }
            val refreshed = repository.getSourceSites().getOrNull()
            _uiState.update {
                it.copy(
                    sourceName = "",
                    sourceUrl = "",
                    sources = refreshed ?: it.sources,
                    notice = SettingsNotice(
                        "接口已添加，下一轮采集时自动生效",
                        SettingsNotice.Section.SOURCE
                    )
                )
            }
            onSaved()
        }
    }

    fun clearImageCache() {
        viewModelScope.launch {
            repository.clearImageCache()
            val storage = repository.getStorageStats().getOrNull()
            _uiState.update {
                it.copy(
                    storage = storage ?: it.storage,
                    notice = SettingsNotice(
                        "图片缓存已清理，海报会在下次浏览时重新加载",
                        SettingsNotice.Section.STORAGE
                    )
                )
            }
        }
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    /**
     * 右栏的采集复查面板改过库（清退 / 推游标）之后只重读「待查几部」这一个数。
     *
     * 不走 [loadAll]：接口列表、已看完、存储三块跟这次改动无关，全量重读等于让屏幕闪一下；
     * 读失败时保留屏幕上的原值——把数抹成 0 会让人以为已经退完了。
     */
    fun refreshReviewPending() {
        viewModelScope.launch {
            val pending = repository.countReviewPending().getOrNull() ?: return@launch
            _uiState.update { it.copy(reviewPending = pending) }
        }
    }

    // ---- 片库备份 ----

    /**
     * 忙/扫描标记必须在按键当场就写进状态，不能等协程真正跑起来才写：
     * 遥控器连按两下都在同一个主线程回合里，标记晚一步到，两次导出就都过了闸门。
     */
    fun loadBackup() {
        _uiState.update {
            it.copy(
                backup = it.backup.copy(
                    scanning = true,
                    permissionNeeded = backup.needsRuntimePermission() && !backup.hasStoragePermission(),
                    staged = backup.hasPendingRestore()
                )
            )
        }
        viewModelScope.launch {
            val scan = backup.scan()
            _uiState.update {
                it.copy(
                    backup = it.backup.copy(
                        scanning = false,
                        exportVolume = scan.exportVolume,
                        entries = scan.entries
                    )
                )
            }
        }
    }

    /**
     * 用户认领了这次片库重建：横幅当场收掉，采集解禁。
     * 判"我已经知道"的依据是这一行按过，不是开机日志里那句 Log——老人不会去看 logcat，
     * 而这条账一直挂着也只是让首页多一条他划不掉的横幅，越挂越容易被当成背景噪声忽略掉。
     */
    fun acknowledgeRecovery() {
        ServiceLocator.acknowledgeLibraryRecovery()
        _uiState.update {
            it.copy(
                backup = it.backup.copy(recoveryNotice = null),
                notice = SettingsNotice(
                    "已确认这次片库重建，自动采集恢复",
                    SettingsNotice.Section.BACKUP
                )
            )
        }
    }

    /**
     * 授权对话框回来时按当场真实的权限状态收掉那张"允许访问存储"的卡片。
     * 不重新问一遍权限，卡片会一直挂到老人下次再进这一组才消失——已经批过了还在催，
     * 看着像"我刚才那一下没点上"，于是又按一次，多导出一份没人要的备份。
     */
    fun onStoragePermissionResult(granted: Boolean) {
        _uiState.update {
            it.copy(
                backup = it.backup.copy(
                    permissionNeeded = backup.needsRuntimePermission() && !backup.hasStoragePermission()
                )
            )
        }
        if (granted) exportLibrary()
    }

    fun exportLibrary() {
        if (_uiState.value.backup.busy) return
        _uiState.update { it.copy(backup = it.backup.copy(busy = true)) }
        viewModelScope.launch {
            when (val outcome = backup.export()) {
                is LibraryBackup.Export.NeedsPermission -> _uiState.update {
                    it.copy(
                        backup = it.backup.copy(
                            busy = false,
                            permissionNeeded = true
                        ),
                        notice = SettingsNotice(
                            "要先允许访问存储，才能把片库写到 U 盘",
                            SettingsNotice.Section.BACKUP
                        )
                    )
                }

                is LibraryBackup.Export.Failed -> _uiState.update {
                    it.copy(
                        backup = it.backup.copy(busy = false),
                        notice = SettingsNotice(exportFailureText(outcome.reason), SettingsNotice.Section.BACKUP)
                    )
                }

                is LibraryBackup.Export.Saved -> {
                    val scan = backup.scan()
                    _uiState.update {
                        it.copy(
                            backup = it.backup.copy(
                                busy = false,
                                exportVolume = scan.exportVolume,
                                entries = scan.entries
                            ),
                            notice = SettingsNotice(
                                "已导出 ${outcome.liveCount} 部、${outcome.progressCount} 条进度到" +
                                    "「${outcome.volume.label}」（${LibraryBackupGate.readableStamp(outcome.stamp)}）",
                                SettingsNotice.Section.BACKUP
                            )
                        )
                    }
                }
            }
        }
    }

    /** 挑一份待恢复的备份。换一份就把上一次的二次确认作废 */
    fun selectBackup(entry: LibraryBackup.Entry) {
        confirmJob?.cancel()
        _uiState.update {
            it.copy(backup = it.backup.copy(selected = entry, armed = false))
        }
    }

    /**
     * 两段式确认（和采后复查同一套路）：第一下只把"要换哪一份"摆清楚并arm上，
     * 第二下才真的排恢复——换片库是不可逆的，一键到位迟早会有一次按错。
     */
    fun requestRestore() {
        val state = _uiState.value.backup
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
        if (state.busy) return
        _uiState.update { it.copy(backup = it.backup.copy(busy = true, armed = false)) }
        viewModelScope.launch {
            when (val outcome = backup.stageRestore(entry)) {
                is LibraryBackup.Restore.Blocked -> _uiState.update {
                    it.copy(
                        backup = it.backup.copy(busy = false, selected = null),
                        notice = SettingsNotice(
                            blockedText(outcome.verdict),
                            SettingsNotice.Section.BACKUP
                        )
                    )
                }

                is LibraryBackup.Restore.Staged -> _uiState.update {
                    it.copy(
                        backup = it.backup.copy(
                            busy = false,
                            selected = null,
                            staged = true
                        ),
                        notice = SettingsNotice(
                            "已排好，重启后这台机器就是这 ${outcome.liveCount} 部" +
                                (if (outcome.retagged > 0) "（${outcome.retagged} 条进度已改到本机名下）" else ""),
                            SettingsNotice.Section.BACKUP
                        )
                    )
                }
            }
        }
    }

    private fun exportFailureText(reason: LibraryBackup.Failure): String = when (reason) {
        LibraryBackup.Failure.NO_TARGET -> "没找到能写入的位置，插好 U 盘再试一次"
        LibraryBackup.Failure.LIBRARY_NOT_READY -> "片库还没准备好，稍等片刻再试一次"
        LibraryBackup.Failure.IO_ERROR -> "这次没能导出来，换个 U 盘再试一次"
    }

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

        val Factory = viewModelFactory {
            initializer {
                SettingsViewModel(ServiceLocator.repository, ServiceLocator.backup)
            }
        }
    }
}
