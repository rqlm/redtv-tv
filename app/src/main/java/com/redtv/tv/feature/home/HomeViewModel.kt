package com.redtv.tv.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.HomeDto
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
    }

    private fun checkInitialization() {
        viewModelScope.launch {
            android.util.Log.d("HomeViewModel", "开始检查初始化状态")
            var attempt = 0
            while (attempt < 60) { // 最多等待 5 分钟
                attempt++
                val initialized = repository.isInitialized()
                android.util.Log.d("HomeViewModel", "第 $attempt 次检查: isInitialized=$initialized")
                if (initialized) {
                    android.util.Log.i("HomeViewModel", "数据库已初始化，加载首页数据")
                    loadHome()
                    return@launch
                }
                kotlinx.coroutines.delay(5000)
            }
            android.util.Log.w("HomeViewModel", "超时：5 分钟内未检测到数据")
            _uiState.update { it.copy(isInitializing = false, isLoading = false, errorMessage = "初始化超时") }
        }
    }

    fun loadHome() {
        viewModelScope.launch {
            // 本地数据库无缓存概念，直接查询
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }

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
        val Factory = viewModelFactory {
            initializer { HomeViewModel(ServiceLocator.repository) }
        }
    }
}
