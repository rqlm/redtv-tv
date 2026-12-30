package com.redtv.tv.feature.home

import com.redtv.tv.core.di.AppNoticer
import com.redtv.tv.core.data.HomeScreenDto
import com.redtv.tv.core.data.LibraryReadiness
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.VideoBriefDto
import com.redtv.tv.core.util.ErrorClassifier
import com.redtv.tv.core.util.NetworkMonitor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.Runs
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainRule = com.redtv.tv.MainDispatcherRule(testDispatcher)

    private val repo = mockk<LocalRepository>()
    private val onlineFlow = MutableStateFlow(true)
    // 默认"迁移链已跑完"：绝大多数用例只关心渲染，不该被首帧门禁拖住
    private val libraryReadyFlow = MutableStateFlow(true)
    private val goneNoticeFlow = MutableStateFlow<String?>(null)
    private val recoveryNoticeFlow = MutableStateFlow<String?>(null)
    /** 首页三类提示走注入的 AppNoticer，不碰全局 ServiceLocator（M2 消全局态）。relaxed：未 stub 的成员返回默认值 */
    private val noticed = mockk<AppNoticer>(relaxed = true)

    private val featured = listOf(VideoBriefDto(id = 1, title = "亮剑", category = "抗战"))
    // 「全部影视」在 DTO 里只剩目录 id，卡面由分页窗口按下标回表取——测试里就用 featured 那条的 id
    private val catalogIds = featured.map { it.id }
    private val screenDto = HomeScreenDto(
        featured = featured,
        latest = featured,
        continueWatch = listOf(ProgressItemDto(videoId = 1, title = "亮剑")),
        catalogIds = catalogIds
    )

    @Before
    fun setup() {
        mockkObject(NetworkMonitor)
        every { NetworkMonitor.isOnline } returns onlineFlow
        every { NetworkMonitor.currentOnline() } returns true
        every { noticed.retryInitialize() } just Runs
        every { noticed.libraryReady } returns libraryReadyFlow
        every { noticed.videoGoneNotice } returns goneNoticeFlow
        every { noticed.libraryRecoveryNotice } returns recoveryNoticeFlow
        every { noticed.consumeVideoGoneNotice() } answers { goneNoticeFlow.value = null }
        every { repo.getContinueWatchFlow() } returns emptyFlow()
        coEvery { repo.isInitialized() } returns true
        coEvery { repo.getHomeScreen() } returns Result.success(screenDto)
    }

    @After
    fun tearDown() {
        unmockkObject(NetworkMonitor)
    }

    @Test
    fun `初始化完成即渲染首页内容`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.isLoading)
        assertFalse(s.isInitializing)
        assertEquals(featured, s.featured)
        assertEquals(catalogIds, s.catalogIds)
        assertNull(s.errorMessage)
    }

    @Test
    fun `分页流是属性不是每次现算`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        // collectAsLazyPagingItems 内部是 remember(this)，以 flow 实例为键。
        // 写成每次重组现算的表达式 → 每次重组都换新实例 → Paging 的内存缓存被打掉，
        // 表现为回前台后滚动位置被拉回第 0 页（风险表 R2）
        assertSame(vm.catalogPager, vm.catalogPager)
    }

    // 项4（用户 2026-11-02）：首页→详情→返回时焦点要落回离开前那张卡。
    // 载体是 ViewModel 层的 lastFocusedKey——它必须跨重组存活（不落进 composable 的 remember，
    // 否则一次重组就复位）、且不被回前台静默刷新吃掉。设备轮量的是焦点真落没落，这里钉的是键存没存。
    @Test
    fun `lastFocusedKey 随 ViewModel 跨刷新存活`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        assertNull(vm.lastFocusedKey)          // 冷启动进门时还没聚焦过任何卡
        vm.lastFocusedKey = "grid-7"           // 用户聚焦某一格
        vm.quietRefresh()                      // 返回首页会触发回前台静默刷新
        advanceUntilIdle()
        assertEquals("grid-7", vm.lastFocusedKey)  // 刷新不能把离开前的焦点键抹掉
    }

    @Test
    fun `首页加载失败显示异常信息`() = runTest(testDispatcher) {
        coEvery { repo.getHomeScreen() } returns Result.failure(Exception("db locked"))

        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        assertEquals("db locked", vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.isLoading.not())
    }

    @Test
    fun `断网事件实时翻转 isOnline 状态`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isOnline)

        onlineFlow.value = false
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isOnline)

        onlineFlow.value = true
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isOnline)
    }

    @Test
    fun `首启片库为空时等待初始化 每轮在线重触发整条初始化链`() = runTest(testDispatcher) {
        var checks = 0
        coEvery { repo.isInitialized() } answers { checks++ >= 2 }

        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        // 第3次起 isInitialized 为真：初始化页退出并成功渲染
        assertFalse(vm.uiState.value.isInitializing)
        assertEquals(featured, vm.uiState.value.featured)
        verify(atLeast = 1) { noticed.retryInitialize() }
    }

    @Test
    fun `初始化超时且在线时报初始化未完成文案`() = runTest(testDispatcher) {
        coEvery { repo.isInitialized() } returns false

        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.isInitializing)
        assertEquals("数据初始化未完成，请检查网络后重试", s.errorMessage)
        verify(exactly = 60) { noticed.retryInitialize() }
        coVerify(exactly = 0) { repo.getHomeScreen() }
    }

    @Test
    fun `初始化超时且断网时报断网文案`() = runTest(testDispatcher) {
        coEvery { repo.isInitialized() } returns false
        every { NetworkMonitor.currentOnline() } returns false

        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        assertEquals(ErrorClassifier.OFFLINE_MSG, vm.uiState.value.errorMessage)
        // 断网期间不重触发初始化（避免必然失败的空转）
        verify(exactly = 0) { noticed.retryInitialize() }
    }

    @Test
    fun `错误页重试回到正常加载`() = runTest(testDispatcher) {
        coEvery { repo.getHomeScreen() } returns Result.failure(Exception("boom"))
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.errorMessage)

        coEvery { repo.getHomeScreen() } returns Result.success(screenDto)
        vm.retryLoad()
        advanceUntilIdle()

        assertNull(vm.uiState.value.errorMessage)
        assertEquals(featured, vm.uiState.value.featured)
    }

    @Test
    fun `回前台静默刷新替换全部影视`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        val newer = listOf(VideoBriefDto(id = 2, title = "上甘岭", category = "抗美援朝"))
        coEvery { repo.getHomeScreen() } returns Result.success(
            HomeScreenDto(featured = featured, latest = featured, catalogIds = newer.map { it.id })
        )
        vm.quietRefresh()
        advanceUntilIdle()

        assertEquals(newer.map { it.id }, vm.uiState.value.catalogIds)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `静默刷新不用旧快照压掉常驻Flow的续播卡片`() = runTest(testDispatcher) {
        val flow = MutableStateFlow<List<ProgressItemDto>>(emptyList())
        every { repo.getContinueWatchFlow() } returns flow
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        val item = ProgressItemDto(videoId = 9, title = "和平年代", episodeIndex = 3)
        flow.value = listOf(item)
        advanceUntilIdle()
        assertEquals(listOf(item), vm.uiState.value.continueWatch)

        // 刷新返回的 continueWatch 是查询瞬间的旧快照（这里刻意留空），不得覆盖 Flow 的结果
        coEvery { repo.getHomeScreen() } returns Result.success(
            HomeScreenDto(featured = featured, latest = featured, catalogIds = catalogIds)
        )
        vm.quietRefresh()
        advanceUntilIdle()

        assertEquals(listOf(item), vm.uiState.value.continueWatch)
    }

    @Test
    fun `常驻进度Flow即时刷新继续观看`() = runTest(testDispatcher) {
        val flow = MutableStateFlow<List<ProgressItemDto>>(emptyList())
        every { repo.getContinueWatchFlow() } returns flow
        // getHomeScreen 也返回空进度，排除初始渲染干扰，专测 Flow 驱动刷新
        coEvery { repo.getHomeScreen() } returns Result.success(HomeScreenDto(featured = featured))

        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.continueWatch.isEmpty())

        val item = ProgressItemDto(videoId = 9, title = "和平年代", episodeIndex = 3)
        flow.value = listOf(item)
        advanceUntilIdle()

        assertEquals(listOf(item), vm.uiState.value.continueWatch)
    }

    @Test
    fun `常驻Flow抛一次后自动重订阅 不把继续观看冻死`() = runTest(testDispatcher) {
        val item = ProgressItemDto(videoId = 9, title = "和平年代", episodeIndex = 3)
        val broken = flow<List<ProgressItemDto>> {
            emit(emptyList())
            throw IllegalStateException("db locked")
        }
        every { repo.getContinueWatchFlow() } returnsMany
            listOf(broken, MutableStateFlow(listOf(item)))
        coEvery { repo.getHomeScreen() } returns Result.success(HomeScreenDto(featured = featured))

        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        // 一次库异常就把列表永久冻住＝用户看到的"看了不进历史记录"，断流必须自己接回来
        assertEquals(listOf(item), vm.uiState.value.continueWatch)
    }

    @Test
    fun `迁移未收尾时首页不开帧 免得点到刚被清退的卡片`() = runTest(testDispatcher) {
        libraryReadyFlow.value = false
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceTimeBy(6_000)
        runCurrent()

        // 门禁放行前一次库都不查：这一刻查到的卡片随时可能被后台清退成墓碑
        assertTrue(vm.uiState.value.isLoading)
        assertEquals(emptyList<Long>(), vm.uiState.value.catalogIds)
        coVerify(exactly = 0) { repo.getHomeScreen() }

        libraryReadyFlow.value = true
        advanceUntilIdle()
        assertEquals(catalogIds, vm.uiState.value.catalogIds)
    }

    @Test
    fun `超时放行后补读过程中保留可操作的首页`() = runTest(testDispatcher) {
        libraryReadyFlow.value = false
        val vm = HomeViewModel(repo, noticed)
        advanceTimeBy(LibraryReadiness.FIRST_LAUNCH_GATE_MS)
        runCurrent()
        coEvery { repo.getHomeScreen() } coAnswers {
            delay(500)
            Result.success(screenDto.copy(catalogIds = listOf(1, 2)))
        }
        libraryReadyFlow.value = true
        runCurrent()
        assertFalse(vm.loadingState.value.isLoading)
        assertEquals(listOf(1L), vm.contentState.value.catalogIds)
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L), vm.contentState.value.catalogIds)
    }

    @Test
    fun `补等封顶后读取失败仍能浏览上次成功内容`() = runTest(testDispatcher) {
        libraryReadyFlow.value = false
        coEvery { repo.getHomeScreen() } returnsMany listOf(
            Result.success(screenDto), Result.failure(IllegalStateException("读取失败"))
        )
        val vm = HomeViewModel(repo, noticed)
        advanceUntilIdle()
        assertEquals(HomeLoadingState(), vm.loadingState.value)
        assertEquals(featured, vm.contentState.value.latest)
    }

    @Test
    fun `门禁首读失败且迁移恰在首读期间完成时补读能收掉错误页`() = runTest(testDispatcher) {
        libraryReadyFlow.value = false
        var first = true
        coEvery { repo.getHomeScreen() } coAnswers {
            if (first) {
                first = false
                delay(500)
                Result.failure(IllegalStateException("读取失败"))
            } else Result.success(screenDto)
        }
        val vm = HomeViewModel(repo, noticed)
        advanceTimeBy(LibraryReadiness.FIRST_LAUNCH_GATE_MS)
        runCurrent()
        libraryReadyFlow.value = true
        advanceUntilIdle()
        assertEquals(HomeLoadingState(), vm.loadingState.value)
        assertEquals(screenDto.continueWatch, vm.continueWatchState.value)
    }

    @Test
    fun `确认下架立即移走续播和焦点 拒绝迟到的旧进度但保留已看完的实时位置`() = runTest(testDispatcher) {
        val progress = MutableStateFlow(screenDto.continueWatch)
        every { repo.getContinueWatchFlow() } returns progress
        val vm = HomeViewModel(repo, noticed)
        advanceUntilIdle()
        val finished = ProgressItemDto(2, "已看完", positionSec = 90, finished = true)
        assertTrue(vm.canOpen(1))
        assertNotNull(vm.resumeItem(1))
        progress.value = screenDto.continueWatch + finished
        runCurrent()
        vm.lastFocusedKey = "resume-1"
        coEvery { repo.getHomeScreen() } returns Result.success(
            HomeScreenDto(continueWatch = listOf(finished.copy(positionSec = 85)), unavailableIds = setOf(1L))
        )
        vm.quietRefresh()
        advanceUntilIdle()
        assertEquals(listOf(finished), vm.continueWatchState.value)
        assertEquals("resume-2", vm.lastFocusedKey)
        assertFalse(vm.canOpen(1))
        assertNull(vm.resumeItem(1))
        assertEquals(finished, vm.resumeItem(2))
        assertEquals("resume-2", vm.replacementKey)
        progress.value = listOf(ProgressItemDto(1, positionSec = 45), finished)
        runCurrent()
        assertEquals(listOf(finished), vm.continueWatchState.value)
        coEvery { repo.getHomeScreen() } returns Result.success(screenDto)
        vm.quietRefresh()
        advanceUntilIdle()
        progress.value = screenDto.continueWatch
        runCurrent()
        assertEquals(screenDto.continueWatch, vm.continueWatchState.value)
    }

    @Test
    fun `补读成功不覆盖常驻进度 即使焦点前面的卡片被删除也不改目标`() = runTest(testDispatcher) {
        libraryReadyFlow.value = false
        val progress = MutableStateFlow(screenDto.continueWatch)
        every { repo.getContinueWatchFlow() } returns progress
        coEvery { repo.getHomeScreen() } returnsMany listOf(
            Result.success(screenDto.copy(catalogIds = listOf(4, 1))), Result.success(screenDto)
        )
        val vm = HomeViewModel(repo, noticed)
        advanceTimeBy(LibraryReadiness.FIRST_LAUNCH_GATE_MS)
        runCurrent()
        vm.lastFocusedKey = "grid-1"
        progress.value = listOf(ProgressItemDto(1, positionSec = 91))
        libraryReadyFlow.value = true
        advanceUntilIdle()
        assertEquals(91, vm.resumeItem(1)?.positionSec)
        assertEquals("grid-1", vm.lastFocusedKey)
        assertNull(vm.replacementKey)
    }

    @Test
    fun `轮播清空优先续播 原来不在首页的键不凭空抢焦`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed)
        advanceUntilIdle()
        vm.lastFocusedKey = "banner"
        coEvery { repo.getHomeScreen() } returns Result.success(screenDto.copy(featured = emptyList()))
        vm.quietRefresh()
        advanceUntilIdle()
        assertEquals("resume-1", vm.replacementKey)
        vm.finishReplacement("resume-1")
        assertNull(vm.replacementKey)
        vm.lastFocusedKey = "grid-88"
        vm.quietRefresh()
        advanceUntilIdle()
        assertNull(vm.replacementKey)
        assertEquals("grid-88", vm.lastFocusedKey)
    }

    @Test
    fun `静默刷新移除焦点卡时优先同位置再向前 最后一栏消失落到搜索`() = runTest(testDispatcher) {
        coEvery { repo.getHomeScreen() } returnsMany listOf(
            listOf(1L, 2L, 3L), listOf(1L, 3L), listOf(1L), emptyList()
        ).map { Result.success(HomeScreenDto(catalogIds = it)) }
        val vm = HomeViewModel(repo, noticed)
        advanceUntilIdle()
        vm.lastFocusedKey = "grid-2"
        for (expected in listOf("grid-3", "grid-1", "search")) {
            vm.quietRefresh()
            advanceUntilIdle()
            assertEquals(expected, vm.lastFocusedKey)
        }
    }

    @Test
    fun `最新一栏消失时就近落向网格 用户已经移到设置时不追焦`() = runTest(testDispatcher) {
        coEvery { repo.getHomeScreen() } returnsMany listOf(
            Result.success(screenDto),
            Result.success(HomeScreenDto(catalogIds = listOf(7L))),
            Result.success(HomeScreenDto())
        )
        val vm = HomeViewModel(repo, noticed)
        advanceUntilIdle()
        vm.lastFocusedKey = "latest-1"
        vm.quietRefresh()
        advanceUntilIdle()
        assertEquals("grid-7", vm.lastFocusedKey)
        vm.lastFocusedKey = "settings"
        assertNull(vm.replacementKey)
        vm.quietRefresh()
        advanceUntilIdle()
        assertEquals("settings", vm.lastFocusedKey)
    }

    @Test
    fun `迁移迟迟不就绪时超时放行 就绪后再补拉一次`() = runTest(testDispatcher) {
        libraryReadyFlow.value = false
        val vm = HomeViewModel(repo, noticed = noticed)
        // 只走满门禁：直接 advanceUntilIdle 会连补拉的封顶一起烧掉，这条要验的是“就绪到了就补拉”
        advanceTimeBy(LibraryReadiness.FIRST_LAUNCH_GATE_MS)
        runCurrent()

        // 门禁到点放行：宁可短暂给出可能含下架卡片的画面，也不能让老人对着转圈
        assertEquals(catalogIds, vm.uiState.value.catalogIds)
        assertTrue(vm.uiState.value.isLoading.not())

        // 放行之后迁移才跑完：补拉一次，把"用户停在首页不动、静默刷新也不触发"的窗口关掉
        val newer = listOf(VideoBriefDto(id = 2, title = "上甘岭", category = "抗美援朝"))
        coEvery { repo.getHomeScreen() } returns Result.success(
            HomeScreenDto(featured = newer, catalogIds = newer.map { it.id })
        )
        libraryReadyFlow.value = true
        advanceUntilIdle()
        assertEquals(newer.map { it.id }, vm.uiState.value.catalogIds)
    }

    /**
     * 补拉的等待必须有上限（P1-1 后半）。旧代码这里是个无超时的 `first { it }`：
     * 迁移链永不到达（卡死、异常被吞）时这个协程就永远挂着，首页于是长期停在
     * “含未清退条目”的那一份库上，点进就是“视频不存在”。
     */
    @Test
    fun `迁移永不到达时补拉按封顶收手不留无限挂起`() = runTest(testDispatcher) {
        libraryReadyFlow.value = false
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()   // 虚拟时间：走满门禁 + 走满补拉封顶

        // 恰好两次：门禁放行刷一次，封顶后再刷一次，到此为止。没有第三次 = 协程已收手，不是挂在 first 上
        coVerify(exactly = 2) { repo.getHomeScreen() }

        // 迁移在封顶之后才到达：这个协程不该再来驱动画面（后续交静默刷新），也不许炸
        val newer = listOf(VideoBriefDto(id = 3, title = "英雄儿女", category = "抗美援朝"))
        coEvery { repo.getHomeScreen() } returns Result.success(
            HomeScreenDto(featured = newer, catalogIds = newer.map { it.id })
        )
        libraryReadyFlow.value = true
        advanceUntilIdle()
        assertEquals(catalogIds, vm.uiState.value.catalogIds)
        coVerify(exactly = 2) { repo.getHomeScreen() }
    }

    @Test
    fun `下架提示落成文案 消费后不再重现`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        assertNull(vm.uiState.value.notice)

        goneNoticeFlow.value = "亮剑"
        advanceUntilIdle()
        assertEquals("《亮剑》已下架，已为你返回首页", vm.uiState.value.notice)

        vm.clearNotice()
        advanceUntilIdle()
        assertNull(vm.uiState.value.notice)
        // 提示是一次性的：源头也得清空，否则下次重建首页 VM 会把旧提示再弹一遍
        assertNull(goneNoticeFlow.value)
    }

    @Test
    fun `查不到片名时提示条也要说清去向`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        goneNoticeFlow.value = ""
        advanceUntilIdle()

        assertEquals("该影片已下架，已为你返回首页", vm.uiState.value.notice)
    }

    // ---- 刷新入口统一（设计文档 §6.4）：三条口径钉住，改一条红一条 ----

    @Test
    fun `两次刷新同时触发时串行执行 不并行写回`() = runTest(testDispatcher) {
        var active = 0
        var maxActive = 0
        coEvery { repo.getHomeScreen() } coAnswers {
            active++
            maxActive = maxOf(maxActive, active)
            delay(REFRESH_PROBE_MS)
            active--
            Result.success(screenDto)
        }

        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        active = 0
        maxActive = 0

        // 回前台静默刷新撞上错误页重试：两次写回交叠的话，后完成的那次会把先完成的整屏压掉
        vm.quietRefresh()
        vm.loadHome()
        advanceUntilIdle()

        assertEquals(1, maxActive)
        coVerify(exactly = 3) { repo.getHomeScreen() }
    }

    @Test
    fun `loadHome 写入 continueWatch`() = runTest(testDispatcher) {
        coEvery { repo.getHomeScreen() } returns Result.success(HomeScreenDto(featured = featured))
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.continueWatch.isEmpty())

        val snapshot = listOf(ProgressItemDto(videoId = 7, title = "地道战", episodeIndex = 2))
        coEvery { repo.getHomeScreen() } returns Result.success(screenDto.copy(continueWatch = snapshot))
        vm.loadHome()
        advanceUntilIdle()

        assertEquals(snapshot, vm.uiState.value.continueWatch)
    }

    @Test
    fun `quietRefresh 不写 continueWatch 免得旧快照压掉常驻Flow的结果`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()
        assertEquals(screenDto.continueWatch, vm.uiState.value.continueWatch)

        // 刷新返回的 continueWatch 是查询瞬间的旧快照（这里刻意留空）
        coEvery { repo.getHomeScreen() } returns Result.success(
            HomeScreenDto(featured = featured, latest = featured, catalogIds = catalogIds)
        )
        vm.quietRefresh()
        advanceUntilIdle()

        assertEquals(screenDto.continueWatch, vm.uiState.value.continueWatch)
    }

    @Test
    fun `静默刷新失败保留当前画面 不弹错误页`() = runTest(testDispatcher) {
        val vm = HomeViewModel(repo, noticed = noticed)
        advanceUntilIdle()

        coEvery { repo.getHomeScreen() } returns Result.failure(Exception("db locked"))
        vm.quietRefresh()
        advanceUntilIdle()

        // 为一次后台刷新掀掉老人正在看的界面，比"这一轮没刷到新片"严重得多
        assertNull(vm.uiState.value.errorMessage)
        assertEquals(catalogIds, vm.uiState.value.catalogIds)
        assertFalse(vm.uiState.value.isLoading)
    }

    private companion object {
        const val REFRESH_PROBE_MS = 50L
    }
}
