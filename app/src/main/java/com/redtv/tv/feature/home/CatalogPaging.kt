package com.redtv.tv.feature.home

import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import androidx.paging.compose.LazyPagingItems
import com.redtv.tv.core.data.VideoBriefDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest

internal enum class CatalogAction { Open, Loading, Retry, Reload }

internal data class CatalogCard(val video: VideoBriefDto, val action: CatalogAction)

/** 首次读取失败时 Paging 可能还没有任何占位。翻页失败只影响相应方向的未加载窗口。 */
internal fun catalogReadFailed(index: Int, count: Int, before: Int, after: Int, states: LoadStates): Boolean =
    states.refresh is LoadState.Error ||
        (index < before && states.prepend is LoadState.Error) ||
        (index in (count - after) until count && states.append is LoadState.Error)

internal fun LazyPagingItems<VideoBriefDto>.readFailedAt(index: Int): Boolean {
    // 快照只取边界。卡面始终由 get(index) 读取，分页才收得到预取信号。
    val window = itemSnapshotList
    return catalogReadFailed(index, itemCount, window.placeholdersBefore, window.placeholdersAfter, loadState.source)
}

/** 目录先于分页快照更新时，保留新目录的落点，不让旧卡面指向另一部片。 */
internal inline fun catalogCardAt(
    index: Int, id: Long, itemCount: Int, failed: (Int) -> Boolean = { false },
    refreshing: Boolean = false, read: (Int) -> VideoBriefDto?
): CatalogCard {
    val card = if (index in 0 until itemCount) read(index) else null
    if (card != null && card.id == id && card.title.isNotBlank()) return CatalogCard(card, CatalogAction.Open)
    val action = when {
        refreshing -> CatalogAction.Loading
        failed(index) -> CatalogAction.Retry
        // 已读到同 ID 的缺卡占位。此时 Paging 没有失败请求，retry() 无效。
        card?.id == id -> CatalogAction.Reload
        else -> CatalogAction.Loading
    }
    return CatalogCard(VideoBriefDto.placeholder(id), action)
}

/**
 * 首页「全部影视」分页取数的配置常量。
 *
 * 目录的**序、滤、计数**由 `HomeUiState.catalogIds`（全量 id）权威决定，分页只按窗口回表取卡面。
 * 分成两半是因为「已看完」那条判据（末集且这一集看过 85%）只在 Kotlin 里有一份实现，
 * 下推 SQL 就会漂；而全量只取 id + 集数（`Daos.getCatalogKeys`）不过几十 KB，摆得起。
 *
 * 五列布局下 pageSize 40 = 8 行，initialLoadSize 120 = 24 行，prefetch 提前 8 行。
 *
 * `enablePlaceholders` 必须为 true：焦点恢复要能跳到任意一行，而远页此时还没加载，
 * 没有占位 `get()` 会越界、先滚后聚焦那条链直接断掉。
 * `maxSize = 400` 把卡面常驻量钉死（≈0.12 MB），片库涨到 6000 部也不变；代价是滚到底会丢远页，
 * 回滚时那一格先露一帧灰底——用户裁定 O2「灰底占位不算动界面」。
 * 约束 `maxSize >= pageSize + 2*prefetchDistance` 由 PagingConfig 自己校验，写错在类初始化就抛。
 */
internal val CatalogPagingConfig = PagingConfig(
    pageSize = 40,
    initialLoadSize = 120,
    prefetchDistance = 40,
    enablePlaceholders = true,
    maxSize = 400
)

/**
 * ids → 分页卡面流（设计文档 §5②/§6.5/§6.6）。
 *
 * `distinctUntilChanged` 是必需的：回前台静默刷新大多拿到同一份目录，而 `flatMapLatest` 一收到新值
 * 就把旧的 Pager 撤掉重建，用户正看着的那一页会被打回第 0 页（滚动位置丢失）。
 * 目录键直接从 contentState 投影，轮播或最新入库变化时也会收到相同的目录。
 * 由 CatalogPagingTest 用 SharedFlow（不吞等值）喂进来验：同一份目录只发出一页，换了目录才再发一页。
 *
 * 那条测试要用 `runCurrent()` 起步、不能只靠 `advanceUntilIdle()`：coroutines-test 1.8.1 实测
 * 后者单独调用时不推进 `backgroundScope` 里的协程（连一条 `launch { a = 1 }` 都不落地）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun catalogPagerFlow(
    ids: Flow<List<Long>>,
    scope: CoroutineScope,
    cards: suspend (List<Long>) -> List<VideoBriefDto>
): Flow<PagingData<VideoBriefDto>> =
    ids.distinctUntilChanged()
        .flatMapLatest { list ->
            Pager(CatalogPagingConfig) { CatalogIdPagingSource(list, cards) }.flow
        }
        .cachedIn(scope)

/**
 * 按下标切片回表取卡面。
 *
 * **页长必须等于请求的 id 切片长度**：Paging 的下标算术全建立在"每页条数可预期"上，
 * 少一条就整体漂移，用户看到的就是翻页重复卡/漏卡。而 `getBriefByIds` 带 `status=1 AND deleted=0`，
 * 条目在"取 id"与"取卡面"之间被打成墓碑是真实会发生的（夜间采集与首页渲染并发），
 * 所以查不到的一律补占位顶上，绝不缩短页长。
 */
internal class CatalogIdPagingSource(
    private val ids: List<Long>,
    private val cards: suspend (List<Long>) -> List<VideoBriefDto>
) : PagingSource<Int, VideoBriefDto>() {

    override fun getRefreshKey(state: PagingState<Int, VideoBriefDto>): Int? =
        state.anchorPosition?.let { maxOf(0, it - state.config.initialLoadSize / 2) }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, VideoBriefDto> {
        // key 是两页之间的边界。刷新取 120 条、前翻取 40 条，不能用本页长度猜上一页的起点。
        val boundary = (params.key ?: 0).coerceIn(0, ids.size)
        val prepend = params is LoadParams.Prepend
        val start = if (prepend) maxOf(0, boundary - params.loadSize) else boundary
        val end = if (prepend) boundary else boundary + minOf(params.loadSize, ids.size - boundary)
        val slice = ids.subList(start, end)
        val rows = try {
            cards(slice)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return LoadResult.Error(e)
        }
        val byId = rows.associateBy { it.id }
        val data = slice.map { byId[it] ?: VideoBriefDto.placeholder(it) }
        return LoadResult.Page(
            data = data,
            prevKey = start.takeIf { it > 0 },
            nextKey = if (end < ids.size) end else null,
            // 占位成立的前提：不给这两头计数，enablePlaceholders 会直接抛
            itemsBefore = start,
            itemsAfter = ids.size - end
        )
    }
}
