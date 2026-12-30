package com.redtv.tv.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.redtv.tv.R
import com.redtv.tv.core.di.rememberAppContainer
import com.redtv.tv.ui.components.BackButton
import com.redtv.tv.ui.components.BigButton
import com.redtv.tv.ui.components.VideoCard
import com.redtv.tv.ui.theme.LoadingIndicator
import com.redtv.tv.ui.theme.reveal
import kotlinx.coroutines.delay

private const val SearchColumns = 6
private const val FocusAttempts = 5
private const val FocusRetryMs = 50L

@Composable
fun SearchScreen(
    onVideoClick: (Long) -> Unit,
    onBack: () -> Unit,
    viewModel: SearchViewModel = viewModel(factory = SearchViewModel.factory(rememberAppContainer())),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SearchContent(
        state = state,
        onQueryChanged = viewModel::onQueryChanged,
        onSubmit = viewModel::submit,
        onRetry = viewModel::retry,
        onVideoClick = { id ->
            viewModel.lastFocusedVideoId = id
            onVideoClick(id)
        },
        onBack = onBack,
        lastFocusedVideoId = viewModel.lastFocusedVideoId,
        onResultFocused = { viewModel.lastFocusedVideoId = it },
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SearchContent(
    state: SearchUiState,
    onQueryChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    onRetry: () -> Unit,
    onVideoClick: (Long) -> Unit,
    onBack: () -> Unit,
    lastFocusedVideoId: Long? = null,
    onResultFocused: (Long) -> Unit = {},
) {
    val backFocus = remember { FocusRequester() }
    val queryFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val firstVisibleFocus = remember { FocusRequester() }
    val restoreFocus = remember { FocusRequester() }
    val focus = remember { SearchFocus() }

    val gridState = rememberLazyGridState()
    val firstVisibleIndex by remember { derivedStateOf { gridState.firstVisibleItemIndex } }
    var restoreId by remember { mutableStateOf<Long?>(null) }
    val currentState by rememberUpdatedState(state)
    val savedId by rememberUpdatedState(lastFocusedVideoId)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val keyboard = LocalSoftwareKeyboardController.current

    // A NavHost reuses the saveable grid position but recreates the focus nodes on return.
    // Run once per resume, independent of edits, loading states and focus updates.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val observedActivity = focus.activity
            val snapshot = currentState
            val resultIds = if (snapshot.status == SearchStatus.Results) snapshot.items.map { it.id } else emptyList()
            val lastId = focus.lastResultId ?: savedId

            suspend fun land(requester: FocusRequester, target: Any): Boolean {
                repeat(FocusAttempts) {
                    withFrameNanos {}
                    if (focus.current == target) return true
                    if (focus.activity != observedActivity || focus.current != null) return false
                    requester.tryRequestFocus()
                    if (focus.current == target) return true
                    delay(FocusRetryMs)
                }
                return false
            }

            suspend fun restoreResult(id: Long): Boolean {
                restoreId = id
                val index = resultIds.indexOf(id)
                // Preserve the restored offset if the card is already in the viewport.
                withFrameNanos {}
                if (focus.activity != observedActivity || focus.current != null) return focus.current == id
                if (gridState.layoutInfo.visibleItemsInfo.none { it.key == id }) gridState.scrollToItem(index)
                return land(restoreFocus, id)
            }

            try {
                val targetId = lastId?.let { id -> resultIds.find { it == id } ?: resultIds.firstOrNull() }
                if (targetId != null && focus.current == null) {
                    if (restoreResult(targetId)) return@repeatOnLifecycle
                    val first = resultIds.first()
                    if (targetId != first && restoreResult(first)) return@repeatOnLifecycle
                }
                land(queryFocus, SearchControl.Query)
            } finally {
                restoreId = null
            }
        }
    }

    val narrow = LocalConfiguration.current.screenWidthDp < 740
    val hasResults = state.status == SearchStatus.Results && state.items.isNotEmpty()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = if (narrow) 16.dp else 48.dp, vertical = if (narrow) 8.dp else 24.dp)
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) focus.activity++
                false
            },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackButton(
                onBack = onBack,
                modifier = Modifier.testTag("search-back").heightIn(min = 48.dp).focusRequester(backFocus)
                    .watchFocus(focus, SearchControl.Back)
                    .focusProperties { down = queryFocus },
            )
            Text(
                text = stringResource(R.string.search_title),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 20.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChanged,
                label = { Text(stringResource(R.string.search_field_label)) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.secondary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                    focusedLabelColor = MaterialTheme.colorScheme.secondary,
                    unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    cursorColor = MaterialTheme.colorScheme.secondary,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    onSubmit()
                }),
                modifier = Modifier.weight(1f).testTag("search-query").focusRequester(queryFocus)
                    .watchFocus(focus, SearchControl.Query)
                    .focusProperties { up = backFocus; down = submitFocus }
                    .onPreviewKeyEvent { event ->
                        // Handle vertical navigation before the editor interprets it as cursor movement.
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionDown -> submitFocus.tryRequestFocus()
                            Key.DirectionUp -> backFocus.tryRequestFocus()
                            else -> false
                        }
                    },
            )
            BigButton(
                text = state.submitLabelQuery?.let { stringResource(R.string.search_submit_query, it) }
                    ?: stringResource(R.string.search_submit),
                onClick = onSubmit,
                modifier = Modifier.testTag("search-submit").widthIn(max = if (narrow) 156.dp else 280.dp)
                    .heightIn(min = 48.dp).focusRequester(submitFocus)
                    .watchFocus(focus, SearchControl.Submit)
                    .focusProperties {
                        up = queryFocus
                        left = queryFocus
                        down = when {
                            hasResults -> firstVisibleFocus
                            state.status == SearchStatus.Error -> retryFocus
                            else -> FocusRequester.Cancel
                        }
                    },
            )
        }
        when (state.status) {
            SearchStatus.Idle -> SearchMessage(
                text = stringResource(if (state.query.isBlank()) R.string.search_idle else R.string.search_submit_hint),
                color = MaterialTheme.colorScheme.onBackground,
                tag = "search-guidance",
            )
            SearchStatus.Loading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LoadingIndicator(color = MaterialTheme.colorScheme.primary)
                SearchMessage(
                    stringResource(R.string.search_loading, state.submittedQuery),
                    MaterialTheme.colorScheme.onBackground, "search-loading"
                )
            }
            SearchStatus.Error -> {
                SearchMessage(
                    stringResource(R.string.search_error, state.submittedQuery),
                    MaterialTheme.colorScheme.error, "search-error"
                )
                BigButton(
                    text = state.retryLabelQuery?.let { stringResource(R.string.search_retry_query, it) }
                        ?: stringResource(R.string.search_retry),
                    onClick = {
                        // Retry removes the focused button as Loading is rendered.
                        submitFocus.tryRequestFocus()
                        onRetry()
                    },
                    modifier = Modifier.testTag("search-retry").heightIn(min = 48.dp).focusRequester(retryFocus)
                        .watchFocus(focus, SearchControl.Retry)
                        .focusProperties { up = submitFocus },
                )
            }
            SearchStatus.Empty -> SearchMessage(
                text = stringResource(R.string.search_empty, state.submittedQuery),
                color = MaterialTheme.colorScheme.onBackground,
                tag = "search-empty",
            )
            SearchStatus.Results -> {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SearchMessage(
                        text = stringResource(R.string.search_submitted_results, state.submittedQuery),
                        color = MaterialTheme.colorScheme.onBackground,
                        tag = "search-submitted",
                    )
                    if (state.hasMore) {
                        Text(
                            text = stringResource(R.string.search_more_results),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(if (narrow) 3 else SearchColumns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().testTag("search-results"),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    itemsIndexed(state.items, key = { _, video -> video.id }) { index, video ->
                        VideoCard(
                            video = video,
                            onClick = { onVideoClick(video.id) },
                            modifier = Modifier.testTag("search-result-${video.id}")
                                .then(if (index == firstVisibleIndex) Modifier.focusRequester(firstVisibleFocus) else Modifier)
                                .then(if (video.id == restoreId) Modifier.focusRequester(restoreFocus) else Modifier)
                                .focusProperties { if (index < SearchColumns) up = submitFocus }
                                .watchFocus(focus, video.id) { onResultFocused(video.id) },
                        )
                    }
                }
            }
        }
    }

    // An explicitly submitted different title starts at the top. The current draft does not
    // affect the submitted results or their scroll position, including on navigation return.
    LaunchedEffect(state.submittedQuery) {
        if (state.status == SearchStatus.Loading) gridState.scrollToItem(0)
    }
}

@Composable
private fun SearchMessage(text: String, color: Color, tag: String) {
    Text(
        text = text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = color,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.testTag(tag).reveal(text, enter = true).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private enum class SearchControl { Back, Query, Submit, Retry }

/** Observe actual focus changes and yield restoration on input or focus landing elsewhere. */
private class SearchFocus {
    var current: Any? = null
    var lastResultId: Long? = null
    var activity: Int = 0
}

private fun Modifier.watchFocus(focus: SearchFocus, target: Any, onFocused: () -> Unit = {}): Modifier =
    onFocusChanged {
        if (it.isFocused) {
            focus.current = target
            focus.activity++
            if (target is Long) focus.lastResultId = target
            onFocused()
        } else if (focus.current == target) {
            focus.current = null
        }
    }

private fun FocusRequester.tryRequestFocus(): Boolean = try {
    requestFocus()
    true
} catch (_: IllegalStateException) {
    false
}
