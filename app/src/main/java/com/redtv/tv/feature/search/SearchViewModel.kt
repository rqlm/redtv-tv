package com.redtv.tv.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SearchViewModel(private val repository: LocalRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    var lastFocusedVideoId: Long? = null

    private var requestJob: Job? = null
    private var requestVersion = 0L

    fun onQueryChanged(query: String) {
        _uiState.value = _uiState.value.copy(query = query)
    }

    fun submit() {
        startSearch(_uiState.value.query.trim())
    }

    fun retry() {
        val submitted = _uiState.value.submittedQuery
        if (submitted.isNotEmpty()) startSearch(submitted)
    }

    private fun startSearch(query: String) {
        val version = ++requestVersion
        requestJob?.cancel()

        val state = _uiState.value
        if (query != state.submittedQuery) lastFocusedVideoId = null
        if (query.isEmpty()) {
            requestJob = null
            lastFocusedVideoId = null
            _uiState.value = SearchUiState(query = state.query)
            return
        }

        _uiState.value = SearchUiState(
            query = state.query,
            submittedQuery = query,
            status = SearchStatus.Loading,
        )
        requestJob = viewModelScope.launch {
            val page = try {
                repository.searchVideos(query).getOrThrow()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (version != requestVersion || !isActive) return@launch

            _uiState.value = _uiState.value.copy(
                status = when {
                    page == null -> SearchStatus.Error
                    page.items.isEmpty() -> SearchStatus.Empty
                    else -> SearchStatus.Results
                },
                items = page?.items.orEmpty(),
                hasMore = page?.hasMore ?: false,
            )
        }
    }

    companion object {
        fun factory(container: AppContainer) = viewModelFactory {
            initializer { SearchViewModel(container.repository) }
        }
    }
}
