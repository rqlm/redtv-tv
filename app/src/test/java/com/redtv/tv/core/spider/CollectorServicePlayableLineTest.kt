package com.redtv.tv.core.spider

import android.content.Context
import android.content.res.AssetManager
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineDao
import com.redtv.tv.core.data.local.SourceCursorDao
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.data.local.VideoDao
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 空壳条目（视频行进去了、线路一条没有）在片库里只剩一张点开就报错的封面。
 *
 * 形态闸门只拦 episodeCount == 1，空白/不可解析的播放串算出 0，原来会直接穿到 insert；
 * 这里把"至少有段能用的线路"提前到入库之前判，并锁住新条目与既有条目的分支边界。
 */
class CollectorServicePlayableLineTest {

    private val service = CollectorService(mockk<Context>(relaxed = true))

    private fun item(playUrl: String) =
        CmsVideoItem(vodId = "1", name = "亮剑", playUrl = playUrl)

    @Test
    fun `空白播放串判为不可播`() {
        assertFalse(service.hasPlayableLine(item("")))
    }

    @Test
    fun `只有线路分隔符判为不可播`() {
        assertFalse(service.hasPlayableLine(item("$$$")))
    }

    @Test
    fun `只有集名没有地址判为不可播`() {
        assertFalse(service.hasPlayableLine(item("第1集$")))
    }

    @Test
    fun `井号格式整段都没地址判为不可播`() {
        assertFalse(service.hasPlayableLine(item("第1集$#第2集$")))
    }

    @Test
    fun `标准多集判为可播`() {
        assertTrue(service.hasPlayableLine(item("第1集\$https://a/1.m3u8#第2集\$https://a/2.m3u8")))
    }

    @Test
    fun `裸 URL 判为可播`() {
        assertTrue(service.hasPlayableLine(item("https://a/1.m3u8")))
    }

    @Test
    fun `坏线路与好线路并存时判为可播`() {
        assertTrue(service.hasPlayableLine(item("###\$\$\$第1集\$https://a/1.m3u8")))
    }

    // ---- 接线：判据必须真的挡在 insert 之前 ----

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

    private fun databaseStub(): Pair<AppDatabase, VideoDao> {
        val videoDao = mockk<VideoDao>(relaxed = true)
        coEvery { videoDao.findByDedupKey(any()) } returns null
        coEvery { videoDao.findDedupCandidates(any(), any()) } returns emptyList()
        coEvery { videoDao.countActiveSeriesWithTitle(any()) } returns 0
        coEvery { videoDao.insert(any()) } returns 0L
        val cursorDao = mockk<SourceCursorDao>(relaxed = true)
        coEvery { cursorDao.getAll() } returns emptyList()
        val database = mockk<AppDatabase>()
        every { database.videoDao() } returns videoDao
        every { database.sourceCursorDao() } returns cursorDao
        every { database.playLineDao() } returns mockk<PlayLineDao>(relaxed = true)
        return database to videoDao
    }

    private fun fetcherReturning(video: CmsVideoItem): CmsFetcher {
        val fetcher = mockk<CmsFetcher>()
        coEvery { fetcher.categories(any()) } returns
            listOf(CmsType(CategoryScope.SITE_FEED_TYPE_ID, "全站混排"))
        coEvery { fetcher.list(any(), any(), any()) } returns
            CmsResponse(raw = JsonObject(emptyMap()), pageCount = 1, items = listOf(video))
        return fetcher
    }

    private fun service(fetcher: CmsFetcher, database: AppDatabase) =
        CollectorService(contextWithModel(), fetcher, databaseProvider = { database })

    @Test
    fun `新条目没有可用播放地址时不入库`() = runTest {
        val (database, videoDao) = databaseStub()
        val fetcher = fetcherReturning(
            CmsVideoItem(
                vodId = "1", name = "亮剑", typeName = "国产剧",
                year = "2005", area = "大陆", playUrl = "$$$", desc = "抗战剧"
            )
        )

        val run = service(fetcher, database).collectFromSite(site, null) { false }

        coVerify(exactly = 0) { videoDao.insert(any()) }
        assertEquals(1, run.outcome.scanned)
        assertEquals(1, run.outcome.rejected)
        assertEquals(0, run.outcome.newVideos)
    }

    @Test
    fun `新条目有可用播放地址时照常入库`() = runTest {
        val (database, videoDao) = databaseStub()
        val fetcher = fetcherReturning(
            CmsVideoItem(
                vodId = "1", name = "亮剑", typeName = "国产剧",
                year = "2005", area = "大陆", desc = "抗战剧",
                playUrl = "第1集\$https://a/1.m3u8#第2集\$https://a/2.m3u8"
            )
        )

        val run = service(fetcher, database).collectFromSite(site, null) { false }

        coVerify(exactly = 1) { videoDao.insert(any()) }
        assertEquals(1, run.outcome.scanned)
        assertEquals(0, run.outcome.rejected)
    }
}
