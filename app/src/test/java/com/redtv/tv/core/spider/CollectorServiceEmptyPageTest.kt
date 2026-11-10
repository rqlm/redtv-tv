package com.redtv.tv.core.spider

import android.content.Context
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceCursorDao
import com.redtv.tv.core.data.local.SourceSiteEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * C-B 的接线面：只测状态机不算修好，循环必须真的对同一页再请求一次。
 */
class CollectorServiceEmptyPageTest {

    private val site = SourceSiteEntity(id = 1, name = "测试源", apiUrl = "https://example.com/api.php/provide/vod")

    private fun emptyPage() = CmsResponse(raw = JsonObject(emptyMap()), pageCount = 5, items = emptyList())

    @Test
    fun `空页先复核同一页，连续两次才落 deepDone`() = runTest {
        val fetcher = mockk<CmsFetcher>()
        coEvery { fetcher.categories(any()) } returns
            listOf(CmsType(CategoryScope.SITE_FEED_TYPE_ID, "全站混排"))
        coEvery { fetcher.list(any(), any(), any()) } returns emptyPage()
        val cursorDao = mockk<SourceCursorDao>(relaxed = true)
        coEvery { cursorDao.getAll() } returns emptyList()
        val database = mockk<AppDatabase>()
        every { database.sourceCursorDao() } returns cursorDao
        val service = CollectorService(mockk<Context>(relaxed = true), fetcher, databaseProvider = { database })

        val run = service.collectFromSite(site, null) { false }

        coVerify(exactly = 2) { fetcher.list(any(), CategoryScope.SITE_FEED_TYPE_ID, 1) }
        coVerify(exactly = 1) { cursorDao.upsert(match { it.deepDone == 1 }) }
        assertNull(run.pausedCursor)
    }
}
