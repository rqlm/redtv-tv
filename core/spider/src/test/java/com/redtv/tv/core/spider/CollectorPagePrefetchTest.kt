package com.redtv.tv.core.spider

import android.content.Context
import android.content.res.AssetManager
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.VideoNormalizer
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineDao
import com.redtv.tv.core.data.local.SourceCursorDao
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.data.local.VideoDao
import com.redtv.tv.core.data.local.VideoEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 2026-12-18 P3 入库批量化：一页只发一次 `findByDedupKeys` 批量查重；
 * 预取命中的条目不再逐条回表，未命中的（新条目）仍照常走入库。
 */
class CollectorPagePrefetchTest {

    private val site = SourceSiteEntity(id = 1, name = "测试源", apiUrl = "https://example.com/api.php/provide/vod")

    private fun contextWithModel(): Context {
        val assets = mockk<AssetManager>()
        every { assets.open(FilterModel.ASSET) } returns ByteArrayInputStream(
            ("block_threshold = 1.01\n" + FilterModel.WEIGHTS_MARKER + "\n").toByteArray()
        )
        val context = mockk<Context>(relaxed = true)
        every { context.assets } returns assets
        return context
    }

    private fun item(name: String, year: String) = CmsVideoItem(
        vodId = name,
        name = name,
        typeName = "国产剧",
        year = year,
        area = "大陆",
        desc = "抗战剧",
        playUrl = "第1集\$https://cdn/1.m3u8\$第2集\$https://cdn/2.m3u8"
    )

    @Suppress("DEPRECATION")
    private fun databaseWith(videoDao: VideoDao): AppDatabase {
        val cursorDao = mockk<SourceCursorDao>(relaxed = true)
        coEvery { cursorDao.getAll() } returns emptyList()
        val database = mockk<AppDatabase>()
        every { database.videoDao() } returns videoDao
        every { database.sourceCursorDao() } returns cursorDao
        every { database.playLineDao() } returns mockk<PlayLineDao>(relaxed = true)
        // insertPlayLines 走 db.withTransaction（Room 2.6.1）：Room 会在事务线程上读这四个边界，
        // 这里只补框架要求的桩，不碰本测真正要验的 DAO 调用次数。
        every { database.transactionExecutor } returns java.util.concurrent.Executor { it.run() }
        every { database.suspendingTransactionId } returns ThreadLocal()
        every { database.beginTransaction() } just Runs
        every { database.setTransactionSuccessful() } just Runs
        every { database.endTransaction() } just Runs
        return database
    }

    private fun fetcherWith(items: List<CmsVideoItem>) = mockk<CmsFetcher>().apply {
        coEvery { categories(any()) } returns listOf(CmsType(CategoryScope.SITE_FEED_TYPE_ID, "全站混排"))
        coEvery { list(any(), any(), any()) } returns CmsResponse(
            raw = JsonObject(emptyMap()),
            pageCount = 1,
            items = items
        )
    }

    @Test
    fun `一页两条只发一次批量查重且命中条目不再逐条回表`() = runTest {
        val existingKey = VideoNormalizer.dedupKey("亮剑", "2005")
        val newKey = VideoNormalizer.dedupKey("雪豹", "2010")

        val videoDao = mockk<VideoDao>(relaxed = true)
        coEvery { videoDao.findByDedupKeys(any()) } returns listOf(
            VideoEntity(id = 9, title = "亮剑", year = "2005", dedupKey = existingKey, deleted = 0, status = 1)
        )
        coEvery { videoDao.findByDedupKey(any()) } returns null
        coEvery { videoDao.insert(any()) } returns 100L

        val database = databaseWith(videoDao)
        val fetcher = fetcherWith(listOf(item("亮剑", "2005"), item("雪豹", "2010")))

        val service = CollectorService(contextWithModel(), fetcher, databaseProvider = { database })
        val run = service.collectFromSite(site, null) { false }

        // 批量查询只发一次，键集合覆盖本页两条
        coVerify(exactly = 1) { videoDao.findByDedupKeys(match { it.containsAll(listOf(existingKey, newKey)) && it.size == 2 }) }
        // 预取命中（亮剑）与预取未命中（雪豹）都不需要再逐条 findByDedupKey
        coVerify(exactly = 0) { videoDao.findByDedupKey(any()) }
        // 只有新条目入库
        coVerify(exactly = 1) { videoDao.insert(any()) }
        assertEquals(2, run.outcome.scanned)
        assertEquals(1, run.outcome.duplicates)
        assertEquals(1, run.outcome.newVideos)
    }

    @Test
    fun `同页重复条目仍按逐条判重只入库一次`() = runTest {
        // 页首快照没有这条键；第一条入库后，第二条必须靠回表认出同页刚插入的行。
        val videoDao = mockk<VideoDao>(relaxed = true)
        coEvery { videoDao.findByDedupKeys(any()) } returns emptyList()
        coEvery { videoDao.findByDedupKey(any()) } returns VideoEntity(
            id = 101,
            title = "雪豹",
            year = "2010",
            dedupKey = "雪豹|2010",
            deleted = 0,
            status = 1
        )
        coEvery { videoDao.insert(any()) } returns 101L

        val database = databaseWith(videoDao)
        val fetcher = fetcherWith(listOf(item("雪豹", "2010"), item("雪豹", "2010")))
        val service = CollectorService(contextWithModel(), fetcher, databaseProvider = { database })

        val run = service.collectFromSite(site, null) { false }

        coVerify(exactly = 1) { videoDao.findByDedupKeys(any()) }
        coVerify(exactly = 1) { videoDao.findByDedupKey(any()) }
        coVerify(exactly = 1) { videoDao.insert(any()) }
        assertEquals(2, run.outcome.scanned)
        assertEquals(1, run.outcome.duplicates)
        assertEquals(1, run.outcome.newVideos)
    }
}
