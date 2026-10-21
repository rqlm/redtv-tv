package com.redtv.tv.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.PlayLineEntity
import com.redtv.tv.core.data.local.VideoEntity
import com.redtv.tv.core.data.local.WatchProgressEntity
import com.redtv.tv.core.data.local.seedProgress
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 开机合并迁移的真实 SQL 层验证（内存库，反射换掉 AppDatabase.INSTANCE，绝不碰设备片库）。
 */
@RunWith(AndroidJUnit4::class)
class LibraryDedupMigrationDbTest {

    private lateinit var db: AppDatabase

    private val desc = "抗日战争时期山东枣庄的三个孩子大壮虎子小银因为崇拜飞虎队而成立了小飞虎队"

    @Before
    fun setup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        swapSingleton(db)
    }

    @After
    fun tearDown() {
        swapSingleton(null)
        db.close()
    }

    private fun swapSingleton(value: AppDatabase?) {
        val f = AppDatabase::class.java.getDeclaredField("INSTANCE")
        f.isAccessible = true
        f.set(null, value)
    }

    private suspend fun video(title: String, year: String, description: String = desc): Long =
        db.videoDao().insert(
            VideoEntity(
                title = title, year = year, description = description,
                dedupKey = "$title|$year", category = "抗战", redTheme = 1
            )
        )

    private suspend fun lines(videoId: Long, siteId: Long, lineName: String, count: Int) {
        for (ep in 1..count) {
            db.playLineDao().insert(
                PlayLineEntity(
                    videoId = videoId, sourceSiteId = siteId, lineName = lineName,
                    episodeIndex = ep, playUrl = "https://x/$siteId$lineName$ep.m3u8"
                )
            )
        }
    }

    private suspend fun activeLineCount(videoId: Long) =
        db.playLineDao().getByVideoId(videoId).size

    @Test
    fun `同形态重复并成一条，线路全保留`() = runTest {
        val keeper = video("刀客家族的女人", "2013")
        val loser = video("刀客家族的女人", "2014")
        lines(keeper, 3, "ffm3u8", 4)
        lines(loser, 4, "dyttm3u8", 4)
        db.seedProgress(
            WatchProgressEntity(deviceId = "dev-a", videoId = loser, episodeIndex = 3, positionSec = 120, updateTime = 1L)
        )

        val stats = LibraryDedupMigration.merge(db)

        assertEquals(1, stats.groups)
        assertEquals(1, stats.tombstones)
        assertEquals(8, activeLineCount(keeper))
        assertEquals(0, activeLineCount(loser))
        assertEquals(1, db.videoDao().countActive())
        assertEquals(null, db.videoDao().getById(loser))
        // 落败条目的观看进度跟着搬到保留条目上
        assertEquals(3, db.progressDao().getProgress("dev-a", keeper)?.episodeIndex)
    }

    @Test
    fun `电影形态让位剧集形态时线路不搬`() = runTest {
        val movie = video("小小飞虎队", "2013")
        val series = video("小小飞虎队", "2011")
        lines(movie, 1, "dbm3u8", 1)
        lines(series, 2, "hhm3u8", 5)

        val stats = LibraryDedupMigration.merge(db)

        assertEquals(0, stats.movedLines)
        assertEquals(1, stats.droppedLines)
        assertEquals(5, activeLineCount(series))
        assertEquals(0, activeLineCount(movie))
        assertEquals(1, db.videoDao().countActive())
        assertEquals(null, db.videoDao().getById(movie))
    }

    @Test
    fun `同站同线路同集序的重复行搬完后只留一条`() = runTest {
        val keeper = video("粟裕大将", "2010")
        val loser = video("粟裕大将", "2012")
        lines(keeper, 3, "ffm3u8", 3)
        lines(loser, 3, "ffm3u8", 3)

        val stats = LibraryDedupMigration.merge(db)

        assertEquals(3, stats.movedLines)
        assertEquals(3, stats.replicatedLines)
        assertEquals(3, activeLineCount(keeper))
    }

    @Test
    fun `不同站点的同名线路各算一套，搬线后不互相覆盖`() = runTest {
        val keeper = video("血色迷雾", "2008")
        val loser = video("血色迷雾", "2009")
        lines(keeper, 3, "ffm3u8", 3)
        lines(loser, 4, "ffm3u8", 3)

        val stats = LibraryDedupMigration.merge(db)

        assertEquals(3, stats.movedLines)
        assertEquals(0, stats.replicatedLines)
        assertEquals(6, activeLineCount(keeper))
    }

    @Test
    fun `保留方已有进度时落败方进度被丢弃`() = runTest {
        val keeper = video("血色迷雾", "2008")
        val loser = video("血色迷雾", "2009")
        lines(keeper, 3, "ffm3u8", 2)
        lines(loser, 4, "dyttm3u8", 2)
        db.seedProgress(WatchProgressEntity(deviceId = "dev-a", videoId = keeper, episodeIndex = 1, positionSec = 10, updateTime = 1L))
        db.seedProgress(WatchProgressEntity(deviceId = "dev-a", videoId = loser, episodeIndex = 2, positionSec = 999, updateTime = 2L))
        db.seedProgress(WatchProgressEntity(deviceId = "dev-b", videoId = loser, episodeIndex = 2, positionSec = 30, updateTime = 3L))

        LibraryDedupMigration.merge(db)

        assertEquals(1, db.progressDao().getProgress("dev-a", keeper)?.episodeIndex)
        assertEquals(2, db.progressDao().getProgress("dev-b", keeper)?.episodeIndex)
    }

    @Test
    fun `跑第二次不再命中任何重复`() = runTest {
        val a = video("子夜", "2007")
        val b = video("子夜", "2008")
        lines(a, 3, "ffm3u8", 3)
        lines(b, 4, "dyttm3u8", 3)

        assertEquals(1, LibraryDedupMigration.merge(db).groups)
        val second = LibraryDedupMigration.merge(db)
        assertEquals(0, second.groups)
        assertEquals(0, second.tombstones)
        assertEquals(1, db.videoDao().countActive())
    }

    @Test
    fun `无重复片库跑迁移不动任何数据`() = runTest {
        val solo = video("亮剑", "2005", "独立团团长李云龙在抗战中率部冲锋的传奇故事")
        lines(solo, 1, "dbm3u8", 2)

        val stats = LibraryDedupMigration.merge(db)

        assertEquals(0, stats.groups)
        assertEquals(2, activeLineCount(solo))
        assertTrue(db.videoDao().getById(solo) != null)
    }
}
