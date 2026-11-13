package com.redtv.tv.core.data.local

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * schema v1→v2 迁移的真实 SQL 层验证：先手工铺一份 v1 库（含一条老源），再拿 v2 的 AppDatabase 打开。
 *
 * 落点是临时文件而不是内存库：内存库开出来就是 v2，走不到 migration 这条路，
 * 而这条路关系到覆盖升级时设备端那份片库会不会被动坏。
 */
@RunWith(AndroidJUnit4::class)
class SchemaMigration1To2Test {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `v1升v2保住原有源并补出role与水位线表`() = runBlocking {
        val file = tmp.newFile("migrated.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { raw ->
            V1_TABLES.forEach { raw.execSQL(it) }
            raw.execSQL(
                "INSERT INTO tb_source_site (id, name, api_url, type, status, create_time) " +
                    "VALUES(1,'老源','https://x/api',0,1,1)"
            )
            raw.execSQL(V1_MASTER_CREATE); raw.execSQL(V1_MASTER_HASH)
            raw.execSQL("PRAGMA user_version = 1")
        }

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
            file.absolutePath
        )
            .addMigrations(AppMigrations.V1_TO_V2, AppMigrations.V2_TO_V3, AppMigrations.V3_TO_V4)
            .build()

        try {
            val sites = db.sourceSiteDao().getAllActive()
            assertEquals(1, sites.size)
            // 老行默认主源：线路排序不能因为加了这个列就变化
            assertEquals(0, sites[0].role)

            db.sourceCursorDao().upsert(
                SourceCursorEntity(siteId = 1L, typeId = 13, categoryName = "国产剧", newestMs = 1_700_000_000_000L, deepDone = 1)
            )
            val cursor = db.sourceCursorDao().getAll().first()
            assertEquals(13, cursor.typeId)
            assertEquals(1, cursor.deepDone)

            // 同一个「站×分类」再写一次必须是覆盖而不是插第二条
            db.sourceCursorDao().upsert(
                SourceCursorEntity(siteId = 1L, typeId = 13, categoryName = "国产剧", newestMs = 1_800_000_000_000L, deepDone = 1)
            )
            assertEquals(1, db.sourceCursorDao().getAll().size)
            assertEquals(1_800_000_000_000L, db.sourceCursorDao().getAll().first().newestMs)
        } finally {
            db.close()
        }
    }

    /** 老库只补列不搬行：tb_video 那份片库一行都不许动 */
    @Test
    fun `迁移不动片库行`() = runBlocking {
        val file = tmp.newFile("keep.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { raw ->
            V1_TABLES.forEach { raw.execSQL(it) }
            raw.execSQL(
                "INSERT INTO tb_video (id, title, year, red_theme, status, create_time, update_time, deleted) " +
                    "VALUES(1,'亮剑','2005',1,1,1,1,0)"
            )
            raw.execSQL(V1_MASTER_CREATE); raw.execSQL(V1_MASTER_HASH)
            raw.execSQL("PRAGMA user_version = 1")
        }

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
            file.absolutePath
        )
            .addMigrations(AppMigrations.V1_TO_V2, AppMigrations.V2_TO_V3, AppMigrations.V3_TO_V4)
            .build()
        try {
            assertEquals("亮剑", db.videoDao().getById(1L)?.title)
        } finally {
            db.close()
        }
    }

    companion object {
        /** 从 app/schemas/.../1.json 抄下来的 v1 建表语句（${TABLE_NAME} 已换成真名） */
        private val V1_VIDEO_SQL =
            "CREATE TABLE IF NOT EXISTS `tb_video` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, " +
                "`year` TEXT, `area` TEXT, `category` TEXT, `cover_url` TEXT, `description` TEXT, `dedup_key` TEXT, " +
                "`remote_vod_id` TEXT, `source_site_id` INTEGER, `type_name` TEXT, `red_theme` INTEGER NOT NULL, " +
                "`status` INTEGER NOT NULL, `create_time` INTEGER NOT NULL, `update_time` INTEGER NOT NULL, `deleted` INTEGER NOT NULL)"

        private val V1_SOURCE_SITE_SQL =
            "CREATE TABLE IF NOT EXISTS `tb_source_site` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`api_url` TEXT NOT NULL, `type` INTEGER NOT NULL, `status` INTEGER NOT NULL, `create_time` INTEGER NOT NULL)"

        private val V1_PLAY_LINE_SQL =
            "CREATE TABLE IF NOT EXISTS `tb_play_line` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `video_id` INTEGER NOT NULL, " +
                "`source_site_id` INTEGER NOT NULL, `line_name` TEXT, `episode_index` INTEGER NOT NULL, `episode_name` TEXT, " +
                "`play_url` TEXT NOT NULL, `weight` INTEGER NOT NULL, `create_time` INTEGER NOT NULL, `update_time` INTEGER NOT NULL, " +
                "`deleted` INTEGER NOT NULL)"

        private val V1_PROGRESS_SQL =
            "CREATE TABLE IF NOT EXISTS `tb_watch_progress` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `device_id` TEXT NOT NULL, " +
                "`video_id` INTEGER NOT NULL, `episode_index` INTEGER NOT NULL, `position_sec` INTEGER NOT NULL, " +
                "`duration_sec` INTEGER NOT NULL, `line_key` TEXT, `update_time` INTEGER NOT NULL)"

        private val V1_TARGET_SQL =
            "CREATE TABLE IF NOT EXISTS `tb_target_list` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `video_id` INTEGER NOT NULL, " +
                "`sort_order` INTEGER NOT NULL, `status` INTEGER NOT NULL, `create_time` INTEGER NOT NULL)"

        /** 迁移后 Room 会逐表逐索引比对 schema，v1 的索引少铺一条就会报"Migration didn't properly handle" */
        private val V1_TABLES = listOf(
            V1_VIDEO_SQL,
            V1_SOURCE_SITE_SQL,
            V1_PLAY_LINE_SQL,
            V1_PROGRESS_SQL,
            V1_TARGET_SQL,
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_tb_video_dedup_key` ON `tb_video` (`dedup_key`)",
            "CREATE INDEX IF NOT EXISTS `index_tb_play_line_video_id_episode_index` ON `tb_play_line` (`video_id`, `episode_index`)",
            "CREATE INDEX IF NOT EXISTS `index_tb_play_line_source_site_id_line_name` ON `tb_play_line` (`source_site_id`, `line_name`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_tb_watch_progress_device_id_video_id` ON `tb_watch_progress` (`device_id`, `video_id`)"
        )

        private val V1_MASTER_CREATE =
            "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)"

        // v1 5e9391cc76848eab4efd662f v1 7684 hashFf1b8fc179fb6210529f540e Room 898181ea5df1628a5b83653951996210 v2 7684
        private val V1_MASTER_HASH =
            "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'v1-placeholder')"
    }
}
