package com.redtv.tv.core.spider

import android.content.Context
import android.content.SharedPreferences
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceSiteDao
import com.redtv.tv.core.data.local.SourceSiteEntity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 普查必须真的挂在采集链上：段预算建立后、源循环之前跑一次，且它挂了也不能把整轮带崩。
 */
class CollectorServiceCensusOrderTest {

    private val siteDao = mockk<SourceSiteDao>()

    private fun context(): Context {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { prefs.getString(any(), any()) } returns null
        every { prefs.edit() } returns editor
        every { editor.remove(any()) } returns editor

        return mockk<Context>(relaxed = true).also {
            every { it.getSharedPreferences(any(), any()) } returns prefs
        }
    }

    @Test
    fun `段首先普查再进源循环`() = runTest {
        // 地址不合规的源：不进网络，只留一条 BadAddress 结论，便于观察"源循环确实跑到了"
        val site = SourceSiteEntity(id = 1, name = "坏地址源", apiUrl = "not-a-url")
        coEvery { siteDao.getAllActive() } returns listOf(site)

        val database = mockk<AppDatabase>()
        every { database.sourceSiteDao() } returns siteDao

        val census = mockk<CertCensus>(relaxed = true)
        val fetcher = mockk<CmsFetcher>()

        val result = CollectorService(context(), fetcher, census, databaseProvider = { database }).collectAll()

        coVerifyOrder {
            siteDao.getAllActive()
            census.runInSegment(any())
        }
        coVerify(exactly = 0) { fetcher.categories(any()) }
        assertTrue(result.siteOutcomes.single().failures.single() is SiteFailure.BadAddress)
        assertEquals(0, result.scanned)
    }
}
