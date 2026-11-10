package com.redtv.tv.core.spider

import android.content.Context
import com.redtv.tv.core.common.rejectsSingleEpisode
import com.redtv.tv.core.data.local.VideoDao
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 形态闸门两道：rejectsMovieForm 只拦"同名剧集已在库 + 来件是单集电影形态"的新条目；
 * rejectsSingleEpisode 不看同名，按用户口径"我要的是电视剧，只有一集的肯定不是，2026 及以后除外"拦。
 */
class MovieFormGateTest {

    private val dao = mockk<VideoDao>(relaxed = true)
    private val service = CollectorService(mockk<Context>())

    private fun item(playUrl: String, name: String = "小小飞虎队") = CmsVideoItem(vodId = "1", name = name, playUrl = playUrl)

    private val d = "\$"

    // ---- maxEpisodeCount ----

    @Test
    fun `多线路取最长线路的集数`() {
        val playUrl = "第1集${d}https://a/1.m3u8#第2集${d}https://a/2.m3u8" + d + d + d + "第1集${d}https://b/1.m3u8"
        assertEquals(2, service.maxEpisodeCount(item(playUrl)))
    }

    @Test
    fun `裸单条地址算电影形态`() {
        assertEquals(1, service.maxEpisodeCount(item("https://a/1.m3u8")))
    }

    @Test
    fun `无播放地址算零集`() {
        assertEquals(0, service.maxEpisodeCount(item("")))
    }

    @Test
    fun `一行装二十集的打包线按集名跨度读`() {
        // 预置库实测《我是传奇》hhm3u8 就这 4 行，旧口径算成 4 集（电影形态），
        // 于是被单集闸门和"剧集形态拒收单集线路"两道守卫误判
        val playUrl = "第21-40集${d}https://a/1.m3u8#第41-60集${d}https://a/2.m3u8" +
            "#第61-80集${d}https://a/3.m3u8#第81-101集完结${d}https://a/4.m3u8"
        assertEquals(101, service.maxEpisodeCount(item(playUrl)))
    }

    @Test
    fun `打包线与逐集线混排时取最长那条的跨度`() {
        val packed = "第1-20集${d}https://a/1.m3u8#第21-40集${d}https://a/2.m3u8"
        val perEpisode = "第1集${d}https://b/1.m3u8#第2集${d}https://b/2.m3u8"
        assertEquals(40, service.maxEpisodeCount(item(packed + d + d + d + perEpisode)))
    }

    // ---- rejectsMovieForm ----

    @Test
    fun `来件是多集时直接放行，不查库`() = runTest {
        assertFalse(dao.rejectsMovieForm("小小飞虎队", 28))
        coVerify(exactly = 0) { dao.countActiveSeriesWithTitle(any()) }
    }

    @Test
    fun `同名剧集已在库时拒收单集来件`() = runTest {
        coEvery { dao.countActiveSeriesWithTitle(any()) } returns 1
        assertTrue(dao.rejectsMovieForm("小小飞虎队", 1))
    }

    @Test
    fun `库里没有剧集形态时放行单集来件`() = runTest {
        coEvery { dao.countActiveSeriesWithTitle(any()) } returns 0
        assertFalse(dao.rejectsMovieForm("小小飞虎队", 1))
    }

    @Test
    fun `归一剧名为空时不查库`() = runTest {
        assertFalse(dao.rejectsMovieForm("《》()", 1))
        coVerify(exactly = 0) { dao.countActiveSeriesWithTitle(any()) }
    }

    @Test
    fun `LIKE 通配符按字面匹配并带上去年份分隔符的前缀`() = runTest {
        val slot = slot<String>()
        coEvery { dao.countActiveSeriesWithTitle(capture(slot)) } returns 0
        dao.rejectsMovieForm("亮%剑", 1)
        assertEquals("亮\\%剑|%", slot.captured)
    }

    // ---- rejectsSingleEpisode ----

    @Test
    fun `只有一集的旧片按电视剧口径拒收`() {
        assertTrue(rejectsSingleEpisode("1965", 1))
        assertTrue(rejectsSingleEpisode("2025", 1))
        // 认不出年份的单集只会是源站拼出来的短片，一样不收
        assertTrue(rejectsSingleEpisode(null, 1))
    }

    @Test
    fun `2026 及以后的单集是还没更完 不动`() {
        assertFalse(rejectsSingleEpisode("2026", 1))
        assertFalse(rejectsSingleEpisode("2027", 1))
    }

    @Test
    fun `多集与零集都不归这道闸门管`() {
        assertFalse(rejectsSingleEpisode("2011", 40))
        // 零集是源站没给播放地址，不是"只有一集"
        assertFalse(rejectsSingleEpisode("2011", 0))
    }
}
