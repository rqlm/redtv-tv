package com.redtv.tv.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.VideoGoneException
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
                    if (e is VideoGoneException) {
                        // 卡片是清退前渲染的，详情页一查就下架了：报片名 + 点亮首页提示条，UI 负责退回
                        viewModelScope.launch {
                            val title = repository.getTitle(videoId)
                            _uiState.update { it.copy(isLoading = false, videoGone = true, goneTitle = title) }
                            ServiceLocator.notifyVideoGone(title)
                        }
                    } else {
                        _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "加载失败") }
                    }
                }
        }
    }

    /**
     * 从播放器返回时补读续播点：只贴三个 resume 字段，不置 isLoading、不重拉线路。
     * 整页重载会让"开始播放"闪回、把用户已选线路和焦点一起冲掉，而这里要的只是一行进度。
     * 失败静默：进度读不到时保留上一次显示即可，不该把详情页变成错误页。
     */
    fun refreshProgress() {
        if (_uiState.value.detail == null) return
        viewModelScope.launch {
            repository.getResumePoint(videoId).onSuccess { resume ->
                _uiState.update { st ->
                    val d = st.detail ?: return@update st
                    st.copy(
                        detail = d.copy(
                            resumeEpisodeIndex = resume?.episodeIndex,
                            resumePositionSec = resume?.positionSec,
                            resumeLineKey = resume?.lineKey
                        )
                    )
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
