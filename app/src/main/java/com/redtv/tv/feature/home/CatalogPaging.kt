package com.redtv.tv.feature.home

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import com.redtv.tv.core.data.VideoBriefDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest

/**
 * 首页「全部影视」分页取数的配置常量。
 *
 * 目录的**序、滤、计数**由 `HomeUiState.catalogIds`（全量 id）权威决定，分页只按窗口回表取卡面。
 * 分成两半是因为「已看完」那条判据（末集且这一集看过 85%）只在 Kotlin 里有一份实现，
 * 下推 SQL 就会漂；而全量只取 id + 集数（`Daos.getCatalogKeys`）不过几十 KB，摆得起。
 *
 * pageSize 40 = 10 行，initialLoadSize 120 = 30 行（官方默认 pageSize*3），prefetch 提前 10 行。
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
 * 生产上 `_catalogIds` 是 MutableStateFlow、本身就吞等值写入，所以这条是接缝上的合同，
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
        val start = (params.key ?: 0).coerceIn(0, ids.size)
        val end = minOf(start + params.loadSize, ids.size)
        val slice = ids.subList(start, end)
        val byId = cards(slice).associateBy { it.id }
        val data = slice.map { byId[it] ?: VideoBriefDto.placeholder(it) }
        return LoadResult.Page(
            data = data,
            prevKey = if (start > 0) maxOf(0, start - params.loadSize) else null,
            nextKey = if (end < ids.size) end else null,
            // 占位成立的前提：不给这两头计数，enablePlaceholders 会直接抛
            itemsBefore = start,
            itemsAfter = ids.size - end
        )
    }
}
