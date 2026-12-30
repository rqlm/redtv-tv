package com.redtv.tv.feature.home

import androidx.paging.PagingConfig
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.redtv.tv.core.data.VideoBriefDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * 首页「全部影视」目录的分页源（设计文档 §5②/§6.5/§6.6）。
 *
 * 这里钉的是三件一旦做错、界面上就直接看得到、而 JVM 之外测不到的事：
 *  - **页长恒等**：Paging 的下标算术全靠"每页返回条数 == 请求的 id 切片长度"，少一条就整体漂移
 *    （表现为翻页看到重复卡/漏卡）；取卡那一步会撞上"刚被打成墓碑"的条目，所以缺卡必须补占位。
 *  - **只按窗口回表**：分页的全部意义就是别把整库卡面取回来，所以 `cards` 只能收到那一段 id。
 *  - **ids 没变不重建**：回前台静默刷新拿到同一份目录时重建分页源，会把用户滚到的位置打回第 0 页。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogPagingTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainRule = com.redtv.tv.MainDispatcherRule(testDispatcher)

    private fun card(id: Long) = VideoBriefDto(id = id, title = "片$id", episodeCount = 8)

    /** 默认取卡实现：id → 卡面，顺序照入参（真实实现走 getBriefByIds 后按入参重排） */
    private val allCards: suspend (List<Long>) -> List<VideoBriefDto> = { ids -> ids.map { card(it) } }

    private fun source(ids: List<Long>, cards: suspend (List<Long>) -> List<VideoBriefDto> = allCards) =
        CatalogIdPagingSource(ids, cards)

    private fun refresh(key: Int? = null, loadSize: Int = PAGE) =
        PagingSource.LoadParams.Refresh(key, loadSize, true)

    private fun append(key: Int, loadSize: Int = PAGE) =
        PagingSource.LoadParams.Append(key, loadSize, true)

    @Test
    fun catalogGrowthBeforeFirstPageUsesTheNewIdWithoutReadingPastTheWindow() {
        val empty = emptyList<VideoBriefDto>()
        val slot = catalogCardAt(0, 42L, empty.size, read = empty::get)
        assertEquals(VideoBriefDto.placeholder(42L), slot.video)
        assertEquals(CatalogAction.Loading, slot.action)
    }

    @Test
    fun reorderedCatalogNeverOffersThePreviousMovieAtTheSamePosition() {
        val old = listOf(card(8L), card(9L))
        val mismatch = catalogCardAt(0, 9L, old.size, read = old::get)
        assertEquals(VideoBriefDto.placeholder(9L), mismatch.video)
        assertEquals(CatalogAction.Loading, mismatch.action)
        assertSame(old[1], catalogCardAt(1, 9L, old.size, read = old::get).video)
    }

    @Test
    fun `未到页保持等待 查到空名只能重新加载 有片名才能打开`() {
        assertEquals(CatalogAction.Loading, catalogCardAt(1, 8, 2) { null }.action)
        assertEquals(CatalogAction.Reload, catalogCardAt(1, 8, 2) { VideoBriefDto.placeholder(8) }.action)
        assertEquals(CatalogAction.Reload, catalogCardAt(1, 8, 2) { card(8).copy(title = "  ") }.action)
        assertEquals(CatalogAction.Open, catalogCardAt(1, 8, 2, failed = { true }) { card(8) }.action)
    }

    @Test
    fun `只有读取失败方向的未就绪格子可重试 首次加载失败允许在原位恢复`() {
        val ok = LoadState.NotLoading(false)
        val error = LoadState.Error(IllegalStateException("read"))
        fun action(index: Int, states: LoadStates): CatalogAction {
            val failed = catalogReadFailed(index, count = 100, before = 20, after = 40, states = states)
            return catalogCardAt(index, 1, 100, { failed }) { if (it in 20..59) card(1) else null }.action
        }
        val back = LoadStates(ok, error, ok)
        val next = LoadStates(ok, ok, error)
        assertEquals(CatalogAction.Retry, action(19, back))
        assertEquals(CatalogAction.Loading, action(60, back))
        assertEquals(CatalogAction.Loading, action(19, next))
        assertEquals(CatalogAction.Retry, action(60, next))
        assertEquals(CatalogAction.Open, action(59, next))
        assertEquals(CatalogAction.Loading, action(60, LoadStates(ok, ok, LoadState.Loading)))
        val firstFailed = catalogReadFailed(500, 0, 0, 0, LoadStates(error, ok, ok))
        assertEquals(CatalogAction.Retry, catalogCardAt(500, 1, 0, { firstFailed }) { error("越界") }.action)
    }

    @Test
    fun `缺卡重读等待时不再触发刷新 失败后允许从当前格子重试`() {
        val hole = VideoBriefDto.placeholder(13)
        val loading = catalogCardAt(12, 13, 40, refreshing = true) { hole }
        assertEquals(CatalogAction.Loading, loading.action)
        assertEquals(CatalogAction.Open, catalogCardAt(12, 13, 40, refreshing = true) { card(13) }.action)
        assertEquals(CatalogAction.Retry, catalogCardAt(12, 13, 40, failed = { true }) { hole }.action)
    }

    @Test
    fun prependAfterAnchoredRefreshReachesTheFirstMovieWithoutGapsOrDuplicates() = runTest(testDispatcher) {
        val ids = (1L..200L).toList()
        val src = source(ids)
        val current = page(src.load(refresh(key = 53, loadSize = 120)))
        val previous = page(src.load(PagingSource.LoadParams.Prepend(requireNotNull(current.prevKey), 40, true)))
        assertEquals((14L..53L).toList(), previous.data.map { it.id })
        val first = page(src.load(PagingSource.LoadParams.Prepend(requireNotNull(previous.prevKey), 40, true)))
        assertNull(first.prevKey)
        assertEquals((1L..173L).toList(), (first.data + previous.data + current.data).map { it.id })
    }

    @Test
    fun cardReadFailureCanBeRetriedWithoutLosingThePage() = runTest(testDispatcher) {
        val failure = IllegalStateException("temporary read failure")
        var first = true
        val src = source(listOf(7L)) { ids ->
            if (first) {
                first = false
                throw failure
            }
            allCards(ids)
        }
        val result = src.load(refresh())
        assertTrue(result is PagingSource.LoadResult.Error)
        assertSame(failure, (result as PagingSource.LoadResult.Error).throwable)
        assertEquals(listOf(card(7L)), page(src.load(refresh())).data)
    }

    @Test
    fun obsoletePageCancellationIsNotAReadFailure() = runTest(testDispatcher) {
        val cancelled = CancellationException("catalog replaced")
        val result = runCatching { source(listOf(7L)) { throw cancelled }.load(refresh()) }
        assertSame(cancelled, result.exceptionOrNull())
    }

    private fun page(
        result: PagingSource.LoadResult<Int, VideoBriefDto>
    ): PagingSource.LoadResult.Page<Int, VideoBriefDto> {
        assertTrue("只允许成功页，实际是 ${result::class.simpleName}", result is PagingSource.LoadResult.Page)
        return result as PagingSource.LoadResult.Page
    }

    // ---- 页长恒等与下标算术 ----

    @Test
    fun `首页从目录头取一段 顺序与目录一致`() = runTest(testDispatcher) {
        val ids = listOf(10L, 11L, 12L, 13L, 14L)

        val p = page(source(ids).load(refresh(loadSize = 3)))

        assertEquals(listOf(10L, 11L, 12L), p.data.map { it.id })
        assertEquals(0, p.itemsBefore)
        assertEquals(2, p.itemsAfter)
        assertNull(p.prevKey)
        assertEquals(3, p.nextKey)
    }

    @Test
    fun `追加页从上一页的尾下标接着取`() = runTest(testDispatcher) {
        val ids = listOf(10L, 11L, 12L, 13L, 14L)

        val p = page(source(ids).load(append(key = 3, loadSize = 2)))

        assertEquals(listOf(13L, 14L), p.data.map { it.id })
        assertEquals(3, p.itemsBefore)
        assertEquals(0, p.itemsAfter)
        val previous = page(source(ids).load(PagingSource.LoadParams.Prepend(requireNotNull(p.prevKey), 2, true)))
        assertEquals(listOf(11L, 12L), previous.data.map { it.id })
        assertNull(p.nextKey)
    }

    @Test
    fun `取到目录末尾就一页收住 没有下一页`() = runTest(testDispatcher) {
        val ids = (1L..10L).toList()

        val p = page(source(ids).load(append(key = 8, loadSize = 5)))

        assertEquals(listOf(9L, 10L), p.data.map { it.id })
        assertEquals(0, p.itemsAfter)
        assertEquals(8, p.itemsBefore)
        assertNull(p.nextKey)
    }

    @Test
    fun `缺卡补占位 页长仍等于请求的切片长度`() = runTest(testDispatcher) {
        val ids = listOf(10L, 11L, 12L)
        // 12 在"取 id"与"取卡面"之间被打成墓碑：getBriefByIds 带 status=1 AND deleted=0，就是查不到
        val missingOne: suspend (List<Long>) -> List<VideoBriefDto> = { slice ->
            slice.filterNot { it == 12L }.map { card(it) }
        }

        val p = page(source(ids, missingOne).load(refresh(loadSize = 3)))

        assertEquals(ids.size, p.data.size)
        assertEquals(ids, p.data.map { it.id })
        val hole = p.data[2]
        assertEquals(VideoBriefDto.placeholder(12L), hole)
        // 占位不许画出任何字：coverUrl=null 走 AsyncImage 既有灰底，不新增 UI 组件（设计 §5②）
        assertEquals("", hole.title)
        assertNull(hole.coverUrl)
    }

    @Test
    fun `页长加前后计数恒等于目录总长`() = runTest(testDispatcher) {
        val ids = (1L..25L).toList()
        for (key in listOf(null, 0, 4, 12, 20, 24, 25)) {
            for (loadSize in listOf(1, 4, 10, 40)) {
                val params = if (key == null) refresh(loadSize = loadSize) else append(key, loadSize)
                val p = page(source(ids).load(params))
                assertEquals("key=$key loadSize=$loadSize", ids.size, p.data.size + p.itemsBefore + p.itemsAfter)
                assertEquals("key=$key loadSize=$loadSize", p.data.size, minOf(loadSize, ids.size - p.itemsBefore))
            }
        }
    }

    @Test
    fun `起点越界夹到目录边界 不抛异常`() = runTest(testDispatcher) {
        val ids = listOf(1L, 2L, 3L)

        val over = page(source(ids).load(append(key = 99, loadSize = 4)))
        assertEquals(emptyList<VideoBriefDto>(), over.data)
        assertEquals(3, over.itemsBefore)
        assertEquals(0, over.itemsAfter)
        assertNull(over.nextKey)

        val negative = page(source(ids).load(append(key = -5, loadSize = 2)))
        assertEquals(listOf(1L, 2L), negative.data.map { it.id })
        assertEquals(0, negative.itemsBefore)
    }

    @Test
    fun `空目录给出一页空的`() = runTest(testDispatcher) {
        val p = page(source(emptyList()).load(refresh()))

        assertEquals(emptyList<VideoBriefDto>(), p.data)
        assertEquals(0, p.itemsBefore)
        assertEquals(0, p.itemsAfter)
        assertNull(p.prevKey)
        assertNull(p.nextKey)
    }

    // ---- 只按窗口回表 ----

    @Test
    fun `只把窗口那一段id交给取卡 不整库取回`() = runTest(testDispatcher) {
        val ids = (1L..6000L).toList()
        val asked = mutableListOf<List<Long>>()
        val spy: suspend (List<Long>) -> List<VideoBriefDto> = { slice ->
            asked.add(slice)
            slice.map { card(it) }
        }

        page(source(ids, spy).load(append(key = 4000, loadSize = 40)))

        assertEquals(1, asked.size)
        assertEquals((4001L..4040L).toList(), asked[0])
    }

    // ---- 刷新锚点 ----

    @Test
    fun `刷新锚点回到可视窗口中点`() = runTest(testDispatcher) {
        val config = PagingConfig(pageSize = PAGE, initialLoadSize = 120, prefetchDistance = PAGE)
        val src = source((1L..500L).toList())

        assertEquals(40, src.getRefreshKey(state(anchorPosition = 100, config = config)))
        assertEquals(0, src.getRefreshKey(state(anchorPosition = 10, config = config)))
        assertEquals(0, src.getRefreshKey(state(anchorPosition = 0, config = config)))
        assertNull(src.getRefreshKey(state(anchorPosition = null, config = config)))
    }

    private fun state(anchorPosition: Int?, config: PagingConfig) =
        PagingState<Int, VideoBriefDto>(emptyList(), anchorPosition, config, 0)

    // ---- 配置取值 ----

    @Test
    fun `分页配置钉住取值并满足maxSize约束`() {
        assertEquals(40, CatalogPagingConfig.pageSize)
        assertEquals(120, CatalogPagingConfig.initialLoadSize)
        assertEquals(40, CatalogPagingConfig.prefetchDistance)
        // 必须 true：远行 get() 才不越界，焦点恢复才能跳到任意一行（设计 §6.6）
        assertTrue(CatalogPagingConfig.enablePlaceholders)
        assertEquals(400, CatalogPagingConfig.maxSize)
        // PagingConfig 的硬约束，写错会在类初始化时抛 IllegalArgumentException
        assertTrue(
            CatalogPagingConfig.maxSize >=
                CatalogPagingConfig.pageSize + 2 * CatalogPagingConfig.prefetchDistance
        )
    }

    // ---- ids 流 → 分页流：只按目录变没变决定重发几次 ----

    /**
     * 把虚拟时间推到稳态。
     *
     * 必须先 `runCurrent()`：coroutines-test 1.8.1 实测在这台机器上，`advanceUntilIdle()` 单独调用
     * 不推进 `backgroundScope` 里的协程（最朴素的一条 `backgroundScope.launch { a = 1 }` 跑完仍是 -1，
     * 而同一条起在 TestScope 上就是 1）；`runCurrent()` 推得动，推过之后 `advanceUntilIdle()` 才接得上。
     * 这条不是本页业务的坑，是仪器坑——判据一律走真 `Pager`，没为测试在生产代码上开洞。
     */
    private fun TestScope.settle() {
        runCurrent()
        advanceUntilIdle()
    }

    @Test
    fun `同一份目录不重发分页流`() = runTest(testDispatcher) {
        // 用 SharedFlow 而不是 StateFlow：StateFlow 自己就会吞掉等值写入，那样这条断言在去掉
        // distinctUntilChanged 之后照样绿，等于没测（记忆 feedback-device-fix-acceptance-bar）
        val ids = MutableSharedFlow<List<Long>>(replay = 1)
        ids.tryEmit(listOf(1L, 2L))
        // 数"发出几页分页数据"：重发一页 = flatMapLatest 把旧 Pager 撤了重建 = 用户滚到的位置被打回第 0 页
        val emitted = mutableListOf<PagingData<VideoBriefDto>>()
        backgroundScope.launch {
            catalogPagerFlow(ids, backgroundScope, cards = allCards).collect { emitted += it }
        }
        settle()
        // 正向对照：第一份目录确实发出过一页。缺了这条，后面两条"没多发"会因为压根没发过而假绿
        assertEquals(1, emitted.size)

        // 回前台静默刷新拿到同一份目录
        ids.tryEmit(listOf(1L, 2L))
        settle()
        assertEquals("同一份目录不该重建分页流", 1, emitted.size)

        // 目录真换了才重建
        ids.tryEmit(listOf(3L))
        settle()
        assertEquals("目录换了才该重建分页流", 2, emitted.size)
    }

    @Test
    fun `目录内容相同但顺序不同也要重建`() = runTest(testDispatcher) {
        // distinctUntilChanged 比的是整份 List 的 equals：换序就是换目录，必须重建
        val ids = MutableSharedFlow<List<Long>>(replay = 1)
        ids.tryEmit(listOf(1L, 2L))
        val emitted = mutableListOf<PagingData<VideoBriefDto>>()
        backgroundScope.launch {
            catalogPagerFlow(ids, backgroundScope, cards = allCards).collect { emitted += it }
        }
        settle()
        assertEquals("正向对照：第一份目录确实发出一页", 1, emitted.size)

        ids.tryEmit(listOf(2L, 1L))
        settle()
        assertEquals("换序等于换目录，该重建", 2, emitted.size)
    }

    private companion object {
        const val PAGE = 40
    }
}
