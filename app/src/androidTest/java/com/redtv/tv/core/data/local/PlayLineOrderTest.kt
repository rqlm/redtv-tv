package com.redtv.tv.core.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.redtv.tv.core.data.LocalRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 主/备两段排序（用户裁定③：同族接口一个做主一个做备用，备用「只在紧急情况顶上」）。
 *
 * 排序落在 SQL 里而不是内存里，是因为取线有两条路（播放候选、详情页线路列表），
 * 两条都要同一段序，写在 Kotlin 里就得各抄一遍还会抄歪。
 * 全程内存库，绝不碰真机片库。
 */
@RunWith(AndroidJUnit4::class)
class PlayLineOrderTest {

    private lateinit var appContext: Context
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        appContext = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(appContext, AppDatabase::class.java).build()
        val f = AppDatabase::class.java.getDeclaredField("INSTANCE")
        f.isAccessible = true
        f.set(null, db)
    }

    @After
    fun tearDown() {
        val f = AppDatabase::class.java.getDeclaredField("INSTANCE")
        f.isAccessible = true
        f.set(null, null)
        db.close()
    }

    private suspend fun site(name: String, role: Int): Long =
        db.sourceSiteDao().insert(SourceSiteEntity(name = name, apiUrl = "https://$name/api", role = role))

    private suspend fun video(title: String): Long =
        db.videoDao().insert(VideoEntity(title = title, category = "抗战"))

    private suspend fun line(videoId: Long, siteId: Long, lineName: String, ep: Int = 1, weight: Int = 0): Long =
        db.playLineDao().insert(
            PlayLineEntity(videoId = videoId, sourceSiteId = siteId, lineName = lineName,
                episodeIndex = ep, playUrl = "https://$lineName/$ep.m3u8", weight = weight)
        )

    @Test
    fun 备用源的线路排在所有主源线路之后_段内仍按权重() = runTest {
        val primary = site("主源", role = 0)
        val backup = site("备用源", role = 1)
        val v = video("红色电波")
        // 备用源的权重给到 999，也压不过主源那条只有 10 分的线路
        line(v, backup, "备1", weight = 999)
        line(v, primary, "主1", weight = 20)
        line(v, primary, "主2", weight = 10)

        assertEquals(listOf("主1", "主2", "备1"), db.playLineDao().getCandidates(v, 1).map { it.lineName })
    }

    @Test
    fun 只有备用源线路时候选照常给出() = runTest {
        val backup = site("备用源", role = 1)
        val v = video("平原游击队")
        line(v, backup, "备1", weight = 3)

        val candidates = db.playLineDao().getCandidates(v, 1)
        assertEquals(1, candidates.size)
        assertEquals("备1", candidates.first().lineName)
    }

    @Test
    fun 线路对不上源行时按主源对待不被降级() = runTest {
        val primary = site("主源", role = 0)
        val v = video("渡江侦察记")
        // 采集写入时源站已被删掉（或历史行压根没有对应源行）：LEFT JOIN 出来 role 是 NULL，
        // 这种线路不能被误当成备用压到最后，否则用户会遇到"明明有线路却排在备用后面"
        line(v, 777L, "查无此源", weight = 30)
        line(v, primary, "主1", weight = 5)

        assertEquals(listOf("查无此源", "主1"), db.playLineDao().getCandidates(v, 1).map { it.lineName })
    }

    @Test
    fun 详情页线路列表把备用排在最后() = runTest {
        val primary = site("主源", role = 0)
        val backup = site("备用源", role = 1)
        val v = video("地道战")
        line(v, backup, "备1", weight = 50)
        line(v, primary, "主1", weight = 1)

        val lines = LocalRepository(appContext).getDetail(v).getOrThrow().lines
        // 播放器在没有记住线路时取 list.first() 当默认线路：这一条顺序就是"备用只顶上"的落点
        assertEquals(listOf("主1", "备1"), lines.map { it.lineName })
        assertTrue(lines.first().lineKey.startsWith("$primary#"))
    }

    @Test
    fun 同一个源站的多集线路仍按集序铺开() = runTest {
        val primary = site("主源", role = 0)
        val v = video("小兵张嘎")
        line(v, primary, "主1", ep = 2)
        line(v, primary, "主1", ep = 1)

        val lines = LocalRepository(appContext).getDetail(v).getOrThrow().lines
        assertEquals(listOf(1, 2), lines.single().episodes.map { it.episodeIndex })
    }
}
