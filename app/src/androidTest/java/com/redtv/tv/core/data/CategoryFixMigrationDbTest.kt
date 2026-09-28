package com.redtv.tv.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.VideoEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 分类校正迁移的真实 SQL 层验证（内存库，反射换掉 AppDatabase.INSTANCE，绝不碰设备片库）。
 */
@RunWith(AndroidJUnit4::class)
class CategoryFixMigrationDbTest {

    private lateinit var db: AppDatabase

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

    private suspend fun video(title: String, year: String, category: String): Long =
        db.videoDao().insert(
            VideoEntity(
                title = title, year = year, description = "$title 的简介",
                dedupKey = "$title|$year", category = category, redTheme = 1
            )
        )

    @Test
    fun `按标题加年份把错归的剧挪回正确分类`() = runTest {
        val id = video("麻雀", "2016", "抗战")

        val updated = CategoryFixMigration.applyFixes(db)

        assertEquals(1, updated)
        assertEquals("谍战", db.videoDao().getById(id)?.category)
    }

    @Test
    fun `库里没有的条目跳过，不误伤同名墓碑行`() = runTest {
        val tombstoned = video("悬崖", "2012", "抗战")
        db.videoDao().markTombstone(tombstoned, 1L)

        val updated = CategoryFixMigration.applyFixes(db)

        assertEquals(0, updated)
        assertEquals("抗战", db.videoDao().findByDedupKey("悬崖|2012")?.category)
        assertNull(db.videoDao().getById(tombstoned))
    }

    @Test
    fun `年份不同不匹配，避免同名异年跟着改`() = runTest {
        val other = video("红高粱", "1988", "年代")

        assertEquals(0, CategoryFixMigration.applyFixes(db))
        assertEquals("年代", db.videoDao().getById(other)?.category)
    }
}
