package com.redtv.tv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.BlockedItemDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.data.ReviewPosition
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 同一部片取消后再次打开也必须重新确认，不能复用旧窗口的点击。 */
class PurgePrompt(val item: ReviewItemDto)

/** 最近一次操作的反馈保留原卡位，已处理的条目不重新加入可裁决集合。 */
data class ReviewResult<T>(val item: T, val index: Int, val text: String) {
    fun cards(rows: List<T>, id: (T) -> Long): List<T> {
        if (rows.any { id(it) == id(item) }) return rows
        return rows.toMutableList().apply { add(index.coerceIn(0, size), item) }
    }
}

data class ReviewUiState(
    val queueRead: SectionRead = SectionRead.LOADING,
    val blockedRead: SectionRead = SectionRead.LOADING,
    val items: List<ReviewItemDto> = emptyList(),
    val truncated: Boolean = false,
    val since: ReviewPosition = ReviewPosition(0, 0),
    /** 仓库分页的末行。界面按分数重排后仍以这条记录为界。 */
    val scannedUntil: ReviewPosition? = null,
    /** 本地模型没装好或权重为空：不为页内行重算（保留库内三态），页头要说明这一句 */
    val modelMissing: Boolean = false,
    val marking: Boolean = false,
    /** 写成功即置位，下一次成功读取才清除，不依赖短暂的提示是否仍可见。 */
    val awaitingNextBatch: Boolean = false,
    val batchNotice: String? = null,
    val blockedPage: Int = 1,
    val hasOlderBlocked: Boolean = false,
    val releasingId: Long? = null,
    val blocked: List<BlockedItemDto> = emptyList(),
    /** 拦停总数，可能大于本页条数——页脚那句「共 N 条」用它 */
    val blockedTotal: Int = 0,
    val pendingPurge: PurgePrompt? = null,
    val purgingId: Long? = null,
    val confirmMarkDone: Boolean = false,
    val purgeResult: ReviewResult<ReviewItemDto>? = null,
    val releaseResult: ReviewResult<BlockedItemDto>? = null,
    /**
     * 库内容版本号：队列读到新数据、清退成功、游标推成功时 +1。
     * 设置页监听它去重读左列「待查 N 部」——面板和那行数字不在同一个 ViewModel 里，
     * 没有这个信号，退完一条后左列还挂着旧数，人只会以为没退掉。
     */
    val dataVersion: Int = 0
) {
    val queueCards get() = purgeResult?.cards(items) { it.videoId } ?: items
    val blockedCards get() = releaseResult?.cards(blocked) { it.videoId } ?: blocked
    val isLoading: Boolean get() = queueRead == SectionRead.LOADING && blockedRead == SectionRead.LOADING
}

/**
 * 采后复查（REVIEW-TOOL）：自动采集会往片库里长片子，而发到老人手里的电视现场没人做红线复查，
 * 所以"逐条看一眼、该退的一键退掉"必须能在电视上做，而不是只能靠我们连 adb 拉库。
 */
class ReviewViewModel(private val repository: LocalRepository, private val noticed: AppNoticer) : ViewModel() {

    private val _uiState = MutableStateFlow(ReviewUiState())
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    private var confirmJob: Job? = null
    private var queueJob: Job? = null
    private var blockedJob: Job? = null
    // 仅用于拦停翻页。保留目标位置，失败时重试同一页，成功后才改变屏幕页码。
    private var blockedPath = emptyList<ReviewPosition>()

    init {
        load()
    }

    fun load() {
        retryQueue()
        retryBlocked()
    }

    fun retryQueue() {
        if (queueJob?.isActive == true || _uiState.value.purgingId != null) return
        confirmJob?.cancel()
        _uiState.update {
            it.copy(queueRead = it.queueRead.start(), pendingPurge = null, confirmMarkDone = false, purgeResult = null)
        }
        queueJob = viewModelScope.launch { readQueue() }
    }

    private suspend fun readQueue(afterMark: Boolean = false) {
        val queue = repository.getReviewQueue().getOrNull()
        if (queue == null || queue.since < _uiState.value.since) {
            _uiState.update {
                it.copy(
                    queueRead = it.queueRead.failure(),
                    batchNotice = if (it.awaitingNextBatch) "本批已记录，未能读取后续条目，请重试读取待查队列" else null
                )
            }
            return
        }
        // 稳定排序，同分沿用时间和 ID 的顺序，未评分排在末尾。分页仍以仓库的扫描边界为准。
        val items = queue.items.sortedWith(
            compareBy<ReviewItemDto> { if (it.redFit < 0.0) Double.MAX_VALUE else it.redFit }
                .thenByDescending { it.needsAttention }
        )
        _uiState.update {
            it.copy(
                queueRead = SectionRead.READY, items = items, truncated = queue.truncated, since = queue.since,
                scannedUntil = queue.scannedUntil, modelMissing = queue.modelMissing,
                dataVersion = if (afterMark) it.dataVersion else it.dataVersion + 1,
                awaitingNextBatch = false,
                batchNotice = when {
                    !it.awaitingNextBatch -> null
                    items.isEmpty() -> "本批复查已完成，暂无后续待查条目"
                    else -> "本批已记录，已显示下一批 ${items.size} 部"
                }
            )
        }
    }

    fun retryBlocked() = loadBlocked(blockedPath)

    fun olderBlocked() {
        val state = _uiState.value
        if (state.blockedRead != SectionRead.READY || !state.hasOlderBlocked) return
        val last = state.blocked.lastOrNull() ?: return
        loadBlocked(blockedPath + ReviewPosition(last.collectedAt, last.videoId))
    }

    fun newerBlocked() {
        if (_uiState.value.blockedRead != SectionRead.READY || blockedPath.isEmpty()) return
        loadBlocked(blockedPath.dropLast(1))
    }

    private fun loadBlocked(path: List<ReviewPosition>) {
        if (blockedJob?.isActive == true || _uiState.value.releasingId != null) return
        blockedPath = path
        _uiState.update { it.copy(blockedRead = it.blockedRead.start(), releaseResult = null) }
        blockedJob = viewModelScope.launch {
            val page = repository.getBlockedPage(before = path.lastOrNull()).getOrNull()
            _uiState.update {
                if (page == null) it.copy(blockedRead = it.blockedRead.failure())
                else it.copy(
                    blockedRead = SectionRead.READY, blocked = page.items, blockedTotal = page.total,
                    blockedPage = path.size + 1, hasOlderBlocked = page.hasMore
                )
            }
        }
    }

    fun purge(item: ReviewItemDto) {
        val state = _uiState.value
        if (state.queueRead != SectionRead.READY || state.marking) return
        if (state.purgingId != null || item !in state.items || state.pendingPurge?.item == item) return
        confirmJob?.cancel()
        _uiState.update { it.copy(pendingPurge = PurgePrompt(item), confirmMarkDone = false, purgeResult = null) }
    }

    fun cancelPurge() {
        _uiState.update { it.copy(pendingPurge = null) }
    }

    fun confirmPurge(prompt: PurgePrompt) {
        val current = _uiState.value
        val item = prompt.item
        if (current.pendingPurge !== prompt || item !in current.items || current.purgingId != null) return
        _uiState.update { it.copy(pendingPurge = null, purgingId = item.videoId) }
        viewModelScope.launch {
            val linesDropped = repository.purgeReviewed(item).getOrNull()
            _uiState.update { state ->
                state.copy(
                    purgingId = null,
                    items = if (linesDropped == null) state.items else state.items.filterNot { it.videoId == item.videoId },
                    purgeResult = ReviewResult(
                        item, state.items.indexOf(item),
                        if (linesDropped == null) "「${item.title}」清退失败，片库没动，请重新进入复查核对后再试"
                        else "「${item.title}」已清退：${linesDropped} 条线路一起下架，采集端不会再采回它"
                    ),
                    dataVersion = if (linesDropped == null) state.dataVersion else state.dataVersion + 1
                )
            }
        }
    }

    /**
     * 放行一条被模型拦停的条目。**故意不弹二次确认**：清退是删除类动作，用户原话要"守卫"；
     * 放行只是把一条不露出的条目放回片库，方向是"更少限制"，多按一次遥控器只会让人以为是卡住了。
     * 放完只重取拦停页，让人当场看见这一条从分区里消失。
     * 放行会把状态改为符合，不再进入待确认队列。
     */
    fun release(item: BlockedItemDto) {
        val state = _uiState.value
        if (state.blockedRead != SectionRead.READY || state.releasingId != null || item !in state.blocked) return
        _uiState.update { it.copy(releasingId = item.videoId, releaseResult = null) }
        viewModelScope.launch {
            // 三态分开说：真改了行才叫"已放行"；UPDATE 命中 0 行是"未放行、片库没动"；读写出错才是"放行失败"。
            // 把第二态并进第一态，屏幕上就成了一句谎话——库里那条压根没被这次点击动过。
            val released = repository.releaseBlocked(item.videoId)
            // 写入与本页复读共用同一把锁。等待期间保留现有焦点节点，复读失败仍按旧值只读。
            val page = repository.getBlockedPage(before = blockedPath.lastOrNull()).getOrNull()
            val message = when {
                released.getOrNull() == true -> "已放行《${item.title}》"
                released.isSuccess -> "《${item.title}》未放行：它已不在拦停分区里，片库没动"
                else -> "放行失败，稍后再试"
            }
            _uiState.update {
                val removed = released.isSuccess
                val total = if (released.getOrNull() == true) (it.blockedTotal - 1).coerceAtLeast(0) else it.blockedTotal
                it.copy(
                    releasingId = null,
                    blockedRead = if (page == null) SectionRead.STALE else SectionRead.READY,
                    blocked = page?.items ?: if (removed) it.blocked - item else it.blocked,
                    blockedTotal = page?.total ?: total,
                    hasOlderBlocked = page?.hasMore ?: it.hasOlderBlocked,
                    releaseResult = ReviewResult(item, it.blocked.indexOf(item), message)
                )
            }
        }
    }

    /**
     * 「本次复查已完成」要按两次。
     *
     * 它推的是游标：按下去之后这一轮的待查条目不再列出，看着像"复查过了"，其实可能是"还没看就翻篇"。
     * 实测就踩过这个——雷电原本待查 2 部，一次误按后设置页变成「无待查」，而《群星闪耀时》还活着。
     * 所以第一次只把后果摆在人眼前（用户原话"给本次复查已完成加二次确认"）；
     * 隔太久没按第二下就自己收回，免得老人按了一次走开、回来随手一按就当成确认。
     */
    fun requestMarkDone() {
        if (_uiState.value.queueRead != SectionRead.READY || _uiState.value.marking) return
        if (_uiState.value.pendingPurge != null || _uiState.value.purgingId != null) return
        if (!_uiState.value.confirmMarkDone) {
            confirmJob?.cancel()
            _uiState.update { it.copy(confirmMarkDone = true, purgeResult = null, batchNotice = null) }
            confirmJob = viewModelScope.launch {
                delay(MARK_DONE_CONFIRM_WINDOW_MS)
                _uiState.update { it.copy(confirmMarkDone = false) }
            }
            return
        }
        confirmJob?.cancel()
        _uiState.update { it.copy(confirmMarkDone = false) }
        markDone()
    }

    private fun markDone() {
        val state = _uiState.value
        val mark = state.scannedUntil ?: return
        if (mark <= state.since) return
        _uiState.update { it.copy(marking = true) }
        queueJob = viewModelScope.launch {
            if (repository.markReviewDone(mark).isFailure) {
                _uiState.update { it.copy(marking = false, batchNotice = "游标没写上，请核对本批后重试") }
                return@launch
            }
            // 已提交的批次不能因下一次读取失败再次变成可操作的旧值。
            _uiState.update {
                it.copy(
                    marking = false, awaitingNextBatch = true,
                    since = mark, scannedUntil = null, items = emptyList(),
                    truncated = false, queueRead = SectionRead.LOADING, dataVersion = it.dataVersion + 1
                )
            }
            readQueue(afterMark = true)
        }
    }

    fun clearBatchNotice() {
        _uiState.update { it.copy(batchNotice = null) }
    }

    fun clearNotice() {
        _uiState.update { it.copy(purgeResult = null, releaseResult = null) }
    }

    companion object {
        /** 确认窗口：够老人读完那一行再抬手按第二下，又不至于让"待确认"一直挂着 */
        const val MARK_DONE_CONFIRM_WINDOW_MS = 30_000L

        fun factory(container: AppContainer) = viewModelFactory {
            initializer { ReviewViewModel(container.repository, container.noticed) }
        }
    }
}
