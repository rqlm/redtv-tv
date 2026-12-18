# TV Interaction Borrowing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Add bounded local title search and remove demonstrated focus/resume defects while retaining the existing red TV interface.

**Architecture:** SearchRepository runs a bound SQL title query over the same visible rows as the catalog. SearchViewModel owns explicit submitted-query state and cancels/version-checks requests. SearchScreen uses existing VideoCard, BigButton, BackButton, lazy results and saved focus/scroll; navigation retains its ViewModel on the search back-stack entry. Detail changes are limited to reproduced defects.

**Tech Stack:** Kotlin, existing Compose Material3/Foundation 1.6.x, Room, coroutines, JUnit4/MockK, existing SQLite JDBC. Gradle 8.7 + JDK17, offline.

**Spec:** docs/superpowers/specs/2026-11-30-tv-interaction-borrowing-design.md

## Global Constraints

- Search only status=1 AND deleted=0 AND mod1_state=1, using parameter binding and literal substring matching (escape %, _, and the escape character).
- Search window: 120 visible cards, fetch 121 to report hasMore; stable create_time DESC, id DESC ordering. No whole-library cards in memory.
- Blank input shows guidance; loading, empty, error/retry, results are distinct. Explicit submit, including IME Search; cancel previous requests, reject late completions. Preserve input, submitted results and last focused result on navigation return.
- Reuse red theme, existing card appearance and automatic line selection. Do not modify content assets, filtering labels/models, manual source lists, dependencies, signing, version, or the user's pre-existing files.
- Device evidence is separate from JVM/compile evidence; never claim remote-control acceptance without per-round logs/screenshots and version/model/round/landing counts.
- Work in the existing feature checkout to retain local offline build inputs and user changes; do not stage or commit other changes. No push/tag/config edits. Store reports under this plan's workspace. cmd.exe is required here (PowerShell host fails CET).

---

### Task 1: Search query and request state

**Files:**
- Create core/data/src/main/java/com/redtv/tv/core/data/SearchRepository.kt (query/pattern/result mapping)
- Modify core/data/src/main/java/com/redtv/tv/core/data/local/VideoDao.kt (bound skinny search query)
- Modify core/data/src/main/java/com/redtv/tv/core/data/LocalRepository.kt (delegate)
- Create core/data/src/test/java/com/redtv/tv/core/data/SearchRepositoryTest.kt (execute production SQL on real in-memory SQLite)
- Create app/src/main/java/com/redtv/tv/feature/search/SearchViewModel.kt and SearchContract.kt
- Create app/src/test/java/com/redtv/tv/feature/search/SearchViewModelTest.kt

**Interfaces:**
- Produces public data class SearchPageDto(val items: List<VideoBriefDto>, val hasMore: Boolean).
- Produces LocalRepository.searchVideos(query: String): Result<SearchPageDto> (trim/blank guard, max 120 plus sentinel).
- SearchViewModel(repository: LocalRepository) : ViewModel; uiState: StateFlow<SearchUiState>; onQueryChanged(String), submit(), retry(); lastFocusedVideoId: Long? for navigation focus retention; companion factory(AppContainer).
- SearchUiState has query:String, submittedQuery:String, status:SearchStatus (Idle, Loading, Empty, Error, Results), items:List<VideoBriefDto>, hasMore:Boolean. UI errors use a fixed friendly string, not SQL exception details.

- [ ] Step 1: Write behavioral tests. SQL fixture includes visible Chinese/English titles, hidden/deleted/doubtful titles, same-time id tie, literal percent/underscore/backslash, and >120 matches. Execute the exact production query with bound parameters. VM tests drive blank -> loading -> result/empty/error -> retry, edited text retention, cancellation and old-result rejection including NonCancellable delayed old work. Hand-derived assertions include visible ids [3,1], no hidden ids, exactly 120 cards and hasMore=true at 121.

VM example:
~~~kotlin
coEvery { repository.searchVideos("潜伏") } returns Result.success(SearchPageDto(listOf(card), false))
vm.onQueryChanged("  潜伏  ")
vm.submit()
runCurrent()
assertEquals(SearchStatus.Results, vm.uiState.value.status)
assertEquals("潜伏", vm.uiState.value.submittedQuery)
assertEquals(listOf(card), vm.uiState.value.items)
~~~

- [ ] Step 2: Run targeted tests before implementing, record feature-missing failures. Command: gradle.bat --offline :core:data:testDebugUnitTest --tests *SearchRepositoryTest :app:testDebugUnitTest --tests *SearchViewModelTest (invoke the fixed Gradle path and JDK17).
- [ ] Step 3: Implement the declared interfaces. Escape with a single chosen escape character, bind the pattern and limit; map skinny rows. Use viewModelScope, a Job and monotonically increasing request id; change id before cancellation, check id and coroutine activity before publishing. Cancellation must never become Error. Empty input cancels and clears. Submit reissues even same query; retry searches submittedQuery while retaining draft input. Keep the production constructor patterns consistent with other ViewModels.
~~~kotlin
val version = ++requestVersion
requestJob?.cancel()
// launch and publish only if version == requestVersion && isActive
~~~
- [ ] Step 4: Re-run targeted tests; self-review SQL visibility, memory limit, and concurrency. Record exact red/green outputs in task report. Do not commit user changes; controller will package working diffs.

### Task 2: TV search screen and navigation

**Files:**
- Create app/src/main/java/com/redtv/tv/feature/search/SearchScreen.kt and focused helper files only if needed
- Modify app/src/main/java/com/redtv/tv/ui/AppNav.kt
- Modify app/src/main/java/com/redtv/tv/feature/home/HomeScreen.kt, HomeSections.kt and HomeGrid.kt/HomeRowCenter.kt only if focus mapping requires a new header key
- Modify app/src/main/res/values/strings.xml for new labels
- Create app/src/androidTest/java/com/redtv/tv/feature/search/SearchScreenComposeTest.kt (do not edit user's HomeScreenComposeTest)

**Interfaces:**
- Consumes Task 1 SearchViewModel/SearchUiState and existing VideoCard/BigButton/BackButton.
- Produces SearchScreen(onVideoClick:(Long)->Unit,onBack:()->Unit,viewModel:SearchViewModel=...) and testable SearchContent state/event rendering.
- HomeScreen gains onOpenSearch:()->Unit with default {} so existing tests/callers remain compatible; HomeContentScope gains trailing defaulted callback. Register route search -> detail/id, Back pops search, Home returns focus to search header chip via existing focus key machinery.

- [ ] Step 1: Write Compose behavioral tests for guidance, submit/IME, empty/error/retry/results, D-pad form->results->form, clicking a result, navigating away and returning to the same offscreen card with saved query/scroll. Add narrow pure tests only for actual focus decisions if required. Tests should exercise real SearchContent, not source strings or mocked UI. Example:
~~~kotlin
compose.onNodeWithTag("search-query").performTextInput("潜伏")
compose.onNodeWithTag("search-submit").performClick()
compose.onNodeWithTag("search-result-7").assertExists()
~~~
- [ ] Step 2: Compile tests against missing screen to capture red, then implement. Input uses OutlinedTextField singleLine with visible label and IME Search; BigButton explicit submit. Show a visible BackButton, query label, friendly state messages and hasMore hint. Results use LazyVerticalGrid or lazy rows, 6 columns, existing VideoCard(focusRing=false), sufficient padding for 1.06 scale.
- [ ] Step 3: Restore saved LazyGrid/List state, remember result focus by video id, request after layout with bounded retries and yield if user moves; initial focus goes to query, submitted searches can move to first result only if user has not moved away. Returning to a missing id falls back to first card then query. Do not key initial focus on mutable full state or steal focus when typing. Input/submit down resolves to real available target; first row up returns to submit; preserve ordinary system keyboard Back handling.
- [ ] Step 4: Add search chip beside settings in the SAME title lazy item, retaining header item counts; reuse chip style. Ensure HomeFocus restoration maps search key to header. Wire navigation. Compile :app:compileDebugAndroidTestKotlin and :app:assembleDebug; run available focused tests. Self-review layout and directional focus.

### Task 3: Detail focus and playback regression

**Files:**
- Modify app/src/main/java/com/redtv/tv/feature/detail/DetailScreen.kt and DetailViewModel.kt only for reproduced gaps
- Extend app/src/test/java/com/redtv/tv/feature/detail/DetailViewModelTest.kt
- Create app/src/androidTest/java/com/redtv/tv/feature/detail/DetailFocusComposeTest.kt; may extract stateless DetailContent without changing visuals

**Interfaces:**
- Consumes existing PlayTarget and real episodeIndex values; no manual source API.
- Produces unchanged public navigation signatures and stable focus across progress/speed-result updates.

- [ ] Step 1: Write failing tests for nonexistent explicitly requested episode (no play), negative resume seconds (0), stale resume episode fallback to actual first episode, same-episode progress retention, different episode reset. Existing tests cover normal refresh and automatic line choice; retain them.
~~~kotlin
assertNull(vm.playTarget(999))
assertEquals(0, vm.playTarget()?.resumeSec)
~~~
- [ ] Step 2: Run DetailViewModelTest to observe exact failures, implement only missing episode/negative time handling. Do not invalidate users' lastClickedEpisode rules or existing tests.
- [ ] Step 3: Reproduce progress-copy focus stealing with Compose test (focus an episode, change resumePositionSec, ensure episode stays focused). Scope entry focus to actual content availability and composition entry; cancel initial retries once ANY user-controlled target has received focus. Empty detail must land on Back. Preserve return episode and scroll using saved state when possible.
- [ ] Step 4: Re-run app/core:data tests, assembleDebug, compileDebugAndroidTestKotlin and lintRelease. Read lint report error and warning counts. Capture attached device inventory read-only; exclude 127.0.0.1:5555 entirely. If no authorized safe device, mark device acceptance pending and deliver code/test evidence.


## Final verification record

- [ ] Requirements coverage checked against spec, working diff reviewed with both spec and quality verdicts.
- [ ] Fixed Gradle/JDK versions recorded, test counts/failures recorded, debug APK path identified as validation build only.
- [ ] Device behavior status reports version × model × rounds × landed counts, with independent logs/screenshots when available; otherwise explicitly pending.
