package com.redtv.tv.feature.settings

import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.ProgressItemDto
import com.redtv.tv.core.data.SourceSiteDto
import com.redtv.tv.core.data.StorageDto
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @get:Rule
    val mainRule = com.redtv.tv.MainDispatcherRule(testDispatcher)

    private val repo = mockk<LocalRepository>()

    private val sites = listOf(SourceSiteDto(id = 1, name = "天堂资源", apiUrl = "https://s.com/api"))
    private val finished = listOf(ProgressItemDto(videoId = 7, title = "亮剑", finished = true))

    /** 每个用例都会走一遍 loadAll，"待查几部"给个默认桩，别让无关用例撞上 no answer found */
    @Before
    fun stubReviewCount() {
        coEvery { repo.countReviewPending() } returns Result.success(0)
    }

    private fun stubLoad(
        storage: StorageDto = StorageDto(imageCacheBytes = 1024, libraryBytes = 2048)
    ) {
        coEvery { repo.getSourceSites() } returns Result.success(sites)
        coEvery { repo.getFinishedWatch() } returns Result.success(finished)
        coEvery { repo.getStorageStats() } returns Result.success(storage)
    }

    @Test
    fun `进入设置页一次读齐三块内容`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.countReviewPending() } returns Result.success(3)

        val vm = SettingsViewModel(repo)
        advanceUntilIdle()

        val s = vm.uiState.value
        assertFalse(s.isLoading)
        assertEquals(sites, s.sources)
        assertEquals(finished, s.finished)
        assertEquals(1024L, s.storage.imageCacheBytes)
        assertEquals(2048L, s.storage.libraryBytes)
        assertEquals(3, s.reviewPending)
    }

    @Test
    fun `待查数读失败时设置页照常出来`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.countReviewPending() } returns Result.failure(Exception("db locked"))

        val vm = SettingsViewModel(repo)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(0, vm.uiState.value.reviewPending)
    }

    @Test
    fun `某块读失败不该把整页卡在加载态`() = runTest(testDispatcher) {
        coEvery { repo.getSourceSites() } returns Result.success(sites)
        coEvery { repo.getFinishedWatch() } returns Result.failure(Exception("db locked"))
        coEvery { repo.getStorageStats() } returns Result.success(StorageDto())
        coEvery { repo.countReviewPending() } returns Result.success(0)

        val vm = SettingsViewModel(repo)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isLoading)
        assertEquals(sites, vm.uiState.value.sources)
        assertTrue(vm.uiState.value.finished.isEmpty())
    }

    @Test
    fun `添加成功清空表单并把新地址列进列表`() = runTest(testDispatcher) {
        stubLoad()
        val added = sites + SourceSiteDto(id = 2, name = "新源", apiUrl = "https://n.com/api")
        coEvery { repo.addSourceSite("新源", "https://n.com/api") } returns null
        coEvery { repo.getSourceSites() } returnsMany listOf(Result.success(sites), Result.success(added))

        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.onSourceNameChange("新源")
        vm.onSourceUrlChange("https://n.com/api")
        vm.addSource()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals("", s.sourceName)
        assertEquals("", s.sourceUrl)
        assertEquals(2, s.sources.size)
        assertEquals(
            SettingsNotice("接口已添加，下一轮采集时自动生效", SettingsNotice.Section.SOURCE),
            s.notice
        )
    }

    /**
     * 填写页把"退回设置页"挂在这个回调上，所以它必须只在成功时响一次：
     * 少了＝老人存完还留在空页面上不知道成没成，多了＝一次保存连退两级。
     */
    @Test
    fun `添加成功才通知界面退回，被拒时不退回`() = runTest(testDispatcher) {
        stubLoad()
        val added = sites + SourceSiteDto(id = 2, name = "新源", apiUrl = "https://n.com/api")
        coEvery { repo.addSourceSite("新源", "https://n.com/api") } returns null
        coEvery { repo.getSourceSites() } returnsMany listOf(Result.success(sites), Result.success(added))

        var saved = 0
        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.onSourceNameChange("新源")
        vm.onSourceUrlChange("https://n.com/api")
        vm.addSource(onSaved = { saved++ })
        advanceUntilIdle()
        assertEquals(1, saved)

        coEvery { repo.addSourceSite("坏源", "ftp://a.com") } returns "接口地址要以 http:// 或 https:// 开头"
        vm.onSourceNameChange("坏源")
        vm.onSourceUrlChange("ftp://a.com")
        vm.addSource(onSaved = { saved++ })
        advanceUntilIdle()
        assertEquals(1, saved)
    }

    @Test
    fun `添加被拒时保留输入并说明原因`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.addSourceSite(any(), any()) } returns "接口地址要以 http:// 或 https:// 开头"

        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.onSourceNameChange("新源")
        vm.onSourceUrlChange("ftp://a.com")
        vm.addSource()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals("新源", s.sourceName)
        assertEquals("ftp://a.com", s.sourceUrl)
        assertEquals(
            SettingsNotice("接口地址要以 http:// 或 https:// 开头", SettingsNotice.Section.SOURCE),
            s.notice
        )
        assertEquals(1, s.sources.size)
    }

    @Test
    fun `清理图片缓存后重读占用`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.clearImageCache() } returns Result.success(Unit)
        coEvery { repo.getStorageStats() } returnsMany listOf(
            Result.success(StorageDto(imageCacheBytes = 1024, libraryBytes = 2048)),
            Result.success(StorageDto(imageCacheBytes = 0, libraryBytes = 2048))
        )

        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.clearImageCache()
        advanceUntilIdle()

        val s = vm.uiState.value
        assertEquals(0L, s.storage.imageCacheBytes)
        // 片库不是缓存：清理动作一点都不能碰它
        assertEquals(2048L, s.storage.libraryBytes)
        // 这句话必须归位到「存储空间」板块，跟着别的板块走就等于用户没看到反馈
        assertEquals(SettingsNotice.Section.STORAGE, s.notice?.section)
        coVerify(exactly = 1) { repo.clearImageCache() }
    }

    @Test
    fun `界面读走反馈后把它清空`() = runTest(testDispatcher) {
        stubLoad()
        coEvery { repo.addSourceSite(any(), any()) } returns "接口地址不能为空"

        val vm = SettingsViewModel(repo)
        advanceUntilIdle()
        vm.addSource()
        advanceUntilIdle()
        assertEquals(
            SettingsNotice("接口地址不能为空", SettingsNotice.Section.SOURCE),
            vm.uiState.value.notice
        )

        vm.clearNotice()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(null, vm.uiState.value.notice)
    }
}
