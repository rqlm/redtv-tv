package com.redtv.tv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.StorageDto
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
    enum class Section { SOURCE, STORAGE }
}

data class SettingsUiState(
    val isLoading: Boolean = true,
    val sources: List<SourceSiteDto> = emptyList(),
    val finished: List<ProgressItemDto> = emptyList(),
    val storage: StorageDto = StorageDto(),
    val reviewPending: Int = 0,
    val sourceName: String = "",
    val sourceUrl: String = "",
    val notice: SettingsNotice? = null
)

class SettingsViewModel(private val repository: LocalRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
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

    companion object {
        val Factory = viewModelFactory {
            initializer { SettingsViewModel(ServiceLocator.repository) }
        }
    }
}
