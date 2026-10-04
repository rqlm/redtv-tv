package com.redtv.tv.feature.home

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.core.util.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class HomeViewModel(private val repository: LocalRepository) : ViewModel() {

    // 冷启动自动聚焦"继续观看"只做一次；标记放 ViewModel 层，返回首页/热恢复不重触发，进程死亡自然重置
    var resumeFocusDone = false

    // 冷启动那次 ON_RESUME 由 loadHome 负责，只跳过一次静默刷新。
    // 同样必须是 ViewModel 层：放 composable 的话每次从详情页返回都会把它重置成"待跳过"，
    // 于是真正那次前台恢复（夜间采集刚跑完，最需要刷新）反而被吃掉
    var skipNextQuietRefresh = true

    // 首页内最后一次获得焦点的卡片键，返回首页时恢复到该卡片（随 ViewModel 跨导航存活）
    var lastFocusedKey: String? = null

    private val _uiState: MutableStateFlow<HomeUiState> = MutableStateFlow(HomeUiState(isLoading = true))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        checkInitialization()
        // 常驻收集观看进度：tb_watch_progress 一变即刷新"继续观看"，无需等页面 resume。
        // 这条流活在整个进程生命周期，抛出去就是首页崩溃，故只记日志、保留上一次列表（界面不闪空）
        viewModelScope.launch {
            try {
                repository.getContinueWatchFlow().collect { list ->
                    _uiState.update { it.copy(continueWatch = list) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "继续观看流中断，保留上次列表", e)
            }
        }
        viewModelScope.launch {
            NetworkMonitor.isOnline.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
            }
        }
    }

    /** 首启等待片库就绪：迁移链一完成立刻醒；断网时退回 5s 节拍重触发采集（首启断网失败原本无重试通道） */
    private fun checkInitialization() {
        viewModelScope.launch {
            if (!repository.isInitialized()) {
                _uiState.update { it.copy(isLoading = false, isInitializing = true, errorMessage = null) }
                var attempt = 0
                var ready = false
                while (attempt < INIT_MAX_ATTEMPTS && !repository.isInitialized()) {
                    attempt++
                    if (!ready) {
                        // 信号只消费一次：迁移链跑完但首采失败时，后续仍按 5s 节拍重试，不会空转
                        ready = withTimeoutOrNull(INIT_POLL_MS) { ServiceLocator.libraryReady.first { it } } != null
                    } else {
                        delay(INIT_POLL_MS)
                    }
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
            val startedAt = android.os.SystemClock.elapsedRealtime()

            repository.getHomeScreen().onSuccess { data ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        featured = data.featured,
                        latest = data.latest,
                        allVideos = data.allVideos,
                        continueWatch = data.continueWatch,
                        errorMessage = null
                    )
                }
                Log.d("HomePerf", "loadHome = ${android.os.SystemClock.elapsedRealtime() - startedAt} ms")
            }.onFailure { e ->
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "加载失败")
                }
            }
        }
    }

    /** 回前台静默刷新片库与轮播：夜间定时采集的新内容无需重启即可见（继续观看由常驻 Flow 实时刷新） */
    fun quietRefresh() {
        viewModelScope.launch {
            repository.getHomeScreen().onSuccess { data ->
                // 不覆盖 continueWatch：刚上报的进度由常驻 Flow 先到，旧快照压回去就是续播卡片闪回
                _uiState.update {
                    it.copy(featured = data.featured, latest = data.latest, allVideos = data.allVideos)
                }
            }.onFailure { e ->
                // 静默刷新失败就维持现有画面：为一次后台刷新弹错误页，等于把老人正在看的界面掀掉
                Log.w(TAG, "静默刷新失败，保留当前片库画面", e)
            }
        }
    }

    companion object {
        private const val TAG = "HomeViewModel"
        // 首启等待最多 5 分钟（60 × 5s），与旧版一致
        private const val INIT_MAX_ATTEMPTS = 60
        private const val INIT_POLL_MS = 5_000L

        val Factory = viewModelFactory {
            initializer { HomeViewModel(ServiceLocator.repository) }
        }
    }
}
