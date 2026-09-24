package com.redtv.tv.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.ServiceLocator
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.CatalogDto
import com.redtv.tv.core.data.VideoBriefDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class BrowseViewModel(private val repository: LocalRepository) : ViewModel() {

    private var catalog: CatalogDto? = null

    private val _uiState = MutableStateFlow(BrowseUiState(isLoading = true))
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            repository.getCatalog()
                .onSuccess { c ->
                    catalog = c
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            total = c.total,
                            categories = c.categories,
                            videos = filter(c.videos, it.selectedCategory),
                            errorMessage = null
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(isLoading = false, errorMessage = e.message ?: "加载失败，请检查网络") }
                }
        }
    }

    fun onCategorySelected(category: String?) {
        val c = catalog ?: return
        _uiState.update {
            it.copy(selectedCategory = category, videos = filter(c.videos, category))
        }
    }

    private fun filter(videos: List<VideoBriefDto>, category: String?): List<VideoBriefDto> =
        if (category == null) videos else videos.filter { it.category == category }

    companion object {
        val Factory = viewModelFactory {
            initializer { BrowseViewModel(ServiceLocator.repository) }
        }
    }
}
