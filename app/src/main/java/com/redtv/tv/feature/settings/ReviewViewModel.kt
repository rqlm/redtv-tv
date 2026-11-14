package com.redtv.tv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.redtv.tv.core.di.AppContainer
import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.BlockedItemDto
import com.redtv.tv.core.data.BlockedPageDto
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ReviewItemDto
import com.redtv.tv.core.data.ReviewQueueDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    /** 这一轮扫到的最后一行入库时间（不是展示项的最大值）：「本次复查已完成」就推它 */
    val scannedUntilMs: Long = 0,
    /** 本地模型没装好或权重为空：不为页内行重算（保留库内三态），页头要说明这一句 */
    val modelMissing: Boolean = false,
    /** 拦停分区（阶段二的账本）：出厂阈值不可达，恒空 */
    val blocked: List<BlockedItemDto> = emptyList(),
    /** 拦停总数，可能大于本页条数——页脚那句「共 N 条」用它 */
    val blockedTotal: Int = 0,
    val confirmMarkDone: Boolean = false,
    val notice: String? = null,
    /**
     * 库内容版本号：队列读到新数据、清退成功、游标推成功时 +1。
     * 设置页监听它去重读左列「待查 N 部」——面板和那行数字不在同一个 ViewModel 里，
     * 没有这个信号，退完一条后左列还挂着旧数，人只会以为没退掉。
     */
    val dataVersion: Int = 0
)

/**
 * 采后复查（REVIEW-TOOL）：自动采集会往片库里长片子，而发到老人手里的电视现场没人做红线复查，
 * 所以"逐条看一眼、该退的一键退掉"必须能在电视上做，而不是只能靠我们连 adb 拉库。
 */
class ReviewViewModel(private val repository: LocalRepository, private val noticed: AppNoticer) : ViewModel() {

    private val _uiState = MutableStateFlow(ReviewUiState())
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    private var confirmJob: Job? = null
    private var loadJob: Job? = null

    init {
        load()
    }

    /**
     * 面板一被选中就会叫一次：构造时 init 已经叫过一次，两次会排在同一个调度回合里。
     * 不取消上一轮，进这一组就等于白查一遍库（`ReviewViewModelTest` 钉住"只查一次"）。
     */
    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val queueResult = repository.getReviewQueue()
            val queue = queueResult.getOrNull() ?: ReviewQueueDto()
            val page = repository.getBlockedPage().getOrNull() ?: BlockedPageDto()
            // 符合度升序＝最像非红的在前（旧通道 fit = 1 - 非红置信度，所以顺序与改造前逐条相同）。
            // UNSCORED(-1) 不参与排序：拿 MAX_VALUE 顶到末位，否则升序会把"模型没给答案"演成"最像非红"。
            // sortedWith 是稳定排序：同分（含空模型时的全部 -1）仍是入库时间倒序，等于今天。
            val items = queue.items.sortedWith(
                compareBy<ReviewItemDto> { if (it.redFit < 0.0) Double.MAX_VALUE else it.redFit }
                    .thenByDescending { it.needsAttention }
            )
            _uiState.update {
                it.copy(
                    isLoading = false, items = items, truncated = queue.truncated, sinceMs = queue.sinceMs,
                    scannedUntilMs = queue.scannedUntilMs, modelMissing = queue.modelMissing,
                    blocked = page.items, blockedTotal = page.total,
                    // 读到新数据才翻版本：读失败时库里没变，不该把左列那个数也拉去重读一遍
                    dataVersion = if (queueResult.isSuccess) it.dataVersion + 1 else it.dataVersion
                )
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
                    },
                    dataVersion = if (linesDropped == null) state.dataVersion else state.dataVersion + 1
                )
            }
        }
    }

    /**
     * 放行一条被模型拦停的条目。**故意不弹二次确认**：清退是删除类动作，用户原话要"守卫"；
     * 放行只是把一条不露出的条目放回片库，方向是"更少限制"，多按一次遥控器只会让人以为是卡住了。
     * 放完立刻重取两页，让人当场看见这一条从分区里消失。它会不会同时出现在上面的待查队列里，
     * 取决于入库时间在游标之前还是之后（`getReviewRows` 带 `create_time > :sinceMs`）——
     * 但无论列不列，它都已经回到片库、首页能看见，这一句不打包票。
     */
    fun release(item: BlockedItemDto) {
        viewModelScope.launch {
            // 三态分开说：真改了行才叫"已放行"；UPDATE 命中 0 行是"未放行、片库没动"；读写出错才是"放行失败"。
            // 把第二态并进第一态，屏幕上就成了一句谎话——库里那条压根没被这次点击动过。
            val released = repository.releaseBlocked(item.videoId)
            _uiState.update {
                it.copy(
                    notice = when {
                        released.getOrNull() == true -> "已放行《${item.title}》"
                        released.isSuccess -> "《${item.title}》未放行：它已不在拦停分区里，片库没动"
                        else -> "放行失败，稍后再试"
                    }
                )
            }
            load()
        }
    }

    /**
     * 「本次复查已完成」要按两次。
     *
     * 它推的是游标：按下去之后这一轮的待查条目不再列出，看着像"复查过了"，其实可能是"还没看就翻篇"。
     * 实测就踩过这个——雷电原本待查 2 部，一次误按后设置页变成「无待查」，而《群星闪耀时》还活着。
     * 所以第一次只把后果摆在人眼前（用户原话"给本次复查已完成加二次确认"）；
     * 隔太久没按第二下就自己收回，免得老人按了一次走开、回来随手一按就当成确认。
     * 「清退这一部」仍是一键无确认，那是用户定的口径，不要顺手也加上。
     */
    fun requestMarkDone() {
        if (!_uiState.value.confirmMarkDone) {
            confirmJob?.cancel()
            _uiState.update { it.copy(confirmMarkDone = true, notice = null) }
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
        // 一行都没扫到（读队列失败，或游标之后确实没有新增）：写任何游标都等于替人翻篇，干脆不写。
        // 早退条件不能再看「列表空不空」——筛完之后，一窗普通新增的页面同样是空的，可那批行
        // 已经逐条看过了，游标必须往前走，否则下一轮还是这一窗。
        if (state.scannedUntilMs <= state.sinceMs) return
        // 推的是仓库给的扫描边界（那一窗眼睛真正扫到的最后一行），不是展示项的最大时间：
        // 展示项被筛过、也按分数重排过，拿它当边界会漏掉夹在中间、没列出来的普通新增（DEF-R-A / A2）。
        val mark = state.scannedUntilMs
        viewModelScope.launch {
            val ok = repository.markReviewDone(mark).isSuccess
            _uiState.update {
                it.copy(
                    notice = when {
                        !ok -> "游标没写上，下次进来还是这一批"
                        state.truncated -> "本次复查已记录，下次进来接着看较新的待查片子"
                        else -> "本次复查已记录，下次进来只看这一轮之后新采的片子"
                    },
                    // 游标一动，左列那个 N 就该跟着重算：本轮看过的条目不再算待查
                    dataVersion = if (ok) it.dataVersion + 1 else it.dataVersion
                )
            }
        }
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    companion object {
        /** 确认窗口：够老人读完那一行再抬手按第二下，又不至于让"待确认"一直挂着 */
        const val MARK_DONE_CONFIRM_WINDOW_MS = 30_000L

        fun factory(container: AppContainer) = viewModelFactory {
            initializer { ReviewViewModel(container.repository, container.noticed) }
        }
    }
}
