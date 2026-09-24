package com.redtv.tv.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.HomeDto
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class HomeViewModel(private val repository: LocalRepository) : ViewModel() {

    // 冷启动自动聚焦"继续观看"只做一次；标记放 ViewModel 层，返回首页/热恢复不重触发，进程死亡自然重置
    var resumeFocusDone = false

    // 首页内最后一次获得焦点的卡片键，返回首页时恢复到该卡片（随 ViewModel 跨导航存活）
    var lastFocusedKey: String? = null

    private val _uiState: MutableStateFlow<HomeUiState> = MutableStateFlow(HomeUiState(isLoading = true))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        checkInitialization()
        // 常驻收集观看进度：tb_watch_progress 一变即刷新"继续观看"，无需等页面 resume
        viewModelScope.launch {
            repository.getContinueWatchFlow().collect { list ->
                _uiState.update { it.copy(continueWatch = list) }
            }
        }
        viewModelScope.launch {
            NetworkMonitor.isOnline.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
            }
        }
    }

    /** 首启等待片库就绪：期间每轮在线重触发采集（首启断网失败原本无重试通道，连网后自动续采） */
    private fun checkInitialization() {
        viewModelScope.launch {
            if (!repository.isInitialized()) {
                _uiState.update { it.copy(isLoading = false, isInitializing = true, errorMessage = null) }
                var attempt = 0
                while (attempt < INIT_MAX_ATTEMPTS && !repository.isInitialized()) {
                    attempt++
                    delay(INIT_POLL_MS)
                    if (NetworkMonitor.currentOnline()) ServiceLocator.retryCollect()
                }
                if (!repository.isInitialized()) {
                    _uiState.update {
                        it.copy(
                            isInitializing = false,
                            errorMessage = ErrorClassifier.classify(
                                null,
                                NetworkMonitor.currentOnline(),
                                "数据初始化未完成，请检查网络后重试"
                            )
                        )
                    }
                    return@launch
                }
            }
            loadHome()
        }
    }

    /** 错误页重试：片库仍为空则回到等待初始化流程，否则正常加载 */
    fun retryLoad() {
        viewModelScope.launch {
            if (!repository.isInitialized()) checkInitialization() else loadHome()
        }
    }

    fun loadHome() {
        viewModelScope.launch {
            // 本地数据库无缓存概念，直接查询
            _uiState.update { it.copy(isLoading = true, isInitializing = false, errorMessage = null) }

            val homeResult = repository.getHome()
            val catalogResult = repository.getCatalog()

            when {
                homeResult.isSuccess && catalogResult.isSuccess -> {
                    renderHome(homeResult.getOrThrow(), catalogResult.getOrThrow())
                }
                homeResult.isFailure -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = homeResult.exceptionOrNull()?.message ?: "加载失败") }
                }
                else -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = catalogResult.exceptionOrNull()?.message ?: "加载失败") }
                }
            }
        }
    }

    private fun renderHome(home: HomeDto, catalog: com.redtv.tv.core.data.CatalogDto) {
        _uiState.update {
            it.copy(
                isLoading = false,
                featured = home.featured,
                latest = home.latest,
                allVideos = catalog.videos,
                continueWatch = home.continueWatch,
                errorMessage = null
            )
        }
    }

    /** 回前台静默刷新片库与轮播：夜间定时采集的新内容无需重启即可见（继续观看由常驻 Flow 实时刷新） */
    fun quietRefresh() {
        viewModelScope.launch {
            repository.getCatalog().onSuccess { catalog ->
                _uiState.update { it.copy(allVideos = catalog.videos) }
            }
            repository.getHome().onSuccess { home ->
                _uiState.update { it.copy(featured = home.featured, latest = home.latest) }
            }
        }
    }

    companion object {
        // 首启等待最多 5 分钟（60 × 5s），与旧版一致
        private const val INIT_MAX_ATTEMPTS = 60
        private const val INIT_POLL_MS = 5_000L

        val Factory = viewModelFactory {
            initializer { HomeViewModel(ServiceLocator.repository) }
        }
    }
}
