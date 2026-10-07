package com.redtv.tv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.data.ReviewQueueDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReviewUiState(
    val isLoading: Boolean = true,
    val items: List<ReviewItemDto> = emptyList(),
    val truncated: Boolean = false,
    val sinceMs: Long = 0,
    val notice: String? = null
)

/**
 * 采后复查（REVIEW-TOOL）：自动采集会往片库里长片子，而发到老人手里的电视现场没人做红线复查，
 * 所以"逐条看一眼、该退的一键退掉"必须能在电视上做，而不是只能靠我们连 adb 拉库。
 */
class ReviewViewModel(private val repository: LocalRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(ReviewUiState())
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            val queue = repository.getReviewQueue().getOrNull() ?: ReviewQueueDto()
            _uiState.update {
                it.copy(isLoading = false, items = queue.items, truncated = queue.truncated, sinceMs = queue.sinceMs)
            }
        }
    }

    /**
     * 一键清退，按的就是用户原话里的那"一键"：不弹二次确认、不做批量勾选。
     * 所以页面上这一行的文字必须把后果说满（下架 + 不再采回），点下去之前人就该知道退的是什么。
     */
    fun purge(item: ReviewItemDto) {
        viewModelScope.launch {
            val linesDropped = repository.purgeReviewed(item.videoId).getOrNull()
            _uiState.update { state ->
                state.copy(
                    items = if (linesDropped == null) state.items else state.items.filterNot { it.videoId == item.videoId },
                    notice = if (linesDropped == null) {
                        "「${item.title}」清退失败，片库没动，可以再按一次"
                    } else {
                        "「${item.title}」已清退：${linesDropped} 条线路一起下架，采集端不会再采回它"
                    }
                )
            }
        }
    }

    fun markDone() {
        viewModelScope.launch {
            val ok = repository.markReviewDone().isSuccess
            _uiState.update {
                it.copy(notice = if (ok) "本次复查已记录，下次进来只看这一轮之后新采的片子" else "游标没写上，下次进来还是这一批")
            }
        }
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer { ReviewViewModel(ServiceLocator.repository) }
        }
    }
}
