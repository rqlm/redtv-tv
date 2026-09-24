package com.redtv.tv.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class DetailViewModel(
    private val repository: LocalRepository,
    private val videoId: Long
) : ViewModel() {

    private val _uiState: MutableStateFlow<DetailUiState> = MutableStateFlow(DetailUiState(isLoading = true))
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private var lineTouchedByUser = false

    init {
        loadDetail()
    }

    fun loadDetail() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            repository.getDetail(videoId)
                .onSuccess { detail ->
                    // copy 保留用户已选线路，重试不清零；首次加载默认选上次播放过的线路
                    _uiState.update { st ->
                        val remembered = detail.resumeLineKey?.let { key ->
                            detail.lines.indexOfFirst { it.lineKey == key }.takeIf { it >= 0 }
                        }
                        st.copy(
                            isLoading = false,
                            detail = detail,
                            errorMessage = null,
                            selectedLineIndex = if (!lineTouchedByUser && remembered != null) remembered else st.selectedLineIndex
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = e.message ?: "加载失败")
                    }
                }
        }
    }

    fun onLineSelected(index: Int) {
        lineTouchedByUser = true
        _uiState.update { it.copy(selectedLineIndex = index) }
    }

    companion object {
        fun factory(videoId: Long) = viewModelFactory {
            initializer { DetailViewModel(ServiceLocator.repository, videoId) }
        }
    }
}
