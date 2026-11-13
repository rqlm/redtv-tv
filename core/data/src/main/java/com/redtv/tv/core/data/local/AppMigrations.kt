package com.redtv.tv.core.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * schema v1→v2：加采集水位线表 + 给源加主/备角色列。
 *
 * 刻意不开 `fallbackToDestructiveMigration`——设备端那份片库是唯一副本，真机推不进去，
 * 破坏性回退等于把"升级"变成"清库"。
 *
 * 代价要说白：换 schema 之前用设置页「片库备份」导出的旧包，identity_hash 与本机对不上，
 * 会被 LibraryBackupGate 的 SCHEMA_MISMATCH 闸拒掉。升级后需要重新导出一次，
 * 这一步在交付说明里必须写出来，不能让老设备以为"备份还在"就直接换密钥。
 */
object AppMigrations {

    val V1_TO_V2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `tb_source_cursor` (" +
                    "`site_id` INTEGER NOT NULL, `type_id` INTEGER NOT NULL, " +
                    "`category_name` TEXT NOT NULL, `newest_ms` INTEGER NOT NULL, " +
                    "`deep_done` INTEGER NOT NULL, `update_time` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`site_id`, `type_id`))"
            )
            // DEFAULT 必须写：ALTER TABLE ADD COLUMN 不带默认值时老行是 NULL，
            // 而实体里 role 是非空 Int，读出来当场崩
            db.execSQL("ALTER TABLE `tb_source_site` ADD COLUMN `role` INTEGER NOT NULL DEFAULT 0")
        }
    }

    /**
     * v2→v3：给 tb_video 加 MOD-1C 三态列。
     *
     * DEFAULT 必须写：不带默认值时老行是 NULL，而实体里 mod1_state 是非空 Int，读出来当场崩；
     * 默认 1 还保证"升级瞬间全部可见"，补判 Worker 之后才逐条改。
     *
     * SQL 单独抽成常量：`Migration2To3SqlTest` 用 sqlite-jdbc 在预置库的副本上跑它，
     * 这样不碰设备也能证明"老行读出来是 1"。
     */
    const val ADD_MOD1_STATE_SQL =
        "ALTER TABLE `tb_video` ADD COLUMN `mod1_state` INTEGER NOT NULL DEFAULT 1"

    val V2_TO_V3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(ADD_MOD1_STATE_SQL)
        }
    }

    /**
     * v3→v4：补 12 个查询索引。
     *
     * 为什么必须单独占一个版本：这批索引是在 v3 **已经随 v0.4.79 发出去之后**才加进 @Entity 的，
     * 合并时没升 version。Room 的 identity_hash 把索引算进 schema，于是老设备（4caf…）与新包
     * （4d12…）在同一版本号上对不上，开库当场抛
     * "Room cannot verify the data integrity"。升级验证在模拟器上真实复现了这条崩溃。
     *
     * 索引全部用 IF NOT EXISTS：老设备的 v3 没有这些索引（要建），而少数内部构建可能已经有
     * （幂等跳过）。收尾时 Room 会按 4.json 校验并重写指纹。
     */
    val V3_TO_V4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // 先收掉旧 v3 里被新索引集顶掉的两个：Room 校验的是索引集合的**完全一致**，
            // 多出来的索引同样判 "Migration didn't properly handle"（模拟器首轮就是栽在这）
            DROPPED_INDICES.forEach(db::execSQL)
            ADDED_INDICES.forEach(db::execSQL)
        }
    }

    /** 旧 v3（4caf 指纹）里有、新 schema 里没有的索引 */
    private val DROPPED_INDICES = listOf(
        "DROP INDEX IF EXISTS `index_tb_play_line_video_id_episode_index`",
        "DROP INDEX IF EXISTS `index_tb_play_line_source_site_id_line_name`"
    )

    /** 与 4.json 里 `CREATE INDEX` 逐字一致；Room 迁移后按整份 schema 校验，名字/列序/unique 都不能漂 */
    private val ADDED_INDICES = listOf(
        "CREATE INDEX IF NOT EXISTS `index_tb_video_deleted_status` " +
            "ON `tb_video` (`deleted`, `status`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_video_title_year_deleted` " +
            "ON `tb_video` (`title`, `year`, `deleted`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_video_source_site_id_deleted_status` " +
            "ON `tb_video` (`source_site_id`, `deleted`, `status`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_video_create_time_deleted` " +
            "ON `tb_video` (`create_time`, `deleted`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_play_line_video_id_deleted_episode_index` " +
            "ON `tb_play_line` (`video_id`, `deleted`, `episode_index`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_play_line_video_id_source_site_id_line_name_deleted_episode_index` " +
            "ON `tb_play_line` (`video_id`, `source_site_id`, `line_name`, `deleted`, `episode_index`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_play_line_source_site_id_line_name_deleted` " +
            "ON `tb_play_line` (`source_site_id`, `line_name`, `deleted`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_watch_progress_device_id_update_time` " +
            "ON `tb_watch_progress` (`device_id`, `update_time`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_source_site_status_api_url` " +
            "ON `tb_source_site` (`status`, `api_url`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_source_site_status_create_time` " +
            "ON `tb_source_site` (`status`, `create_time`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_target_list_status_sort_order` " +
            "ON `tb_target_list` (`status`, `sort_order`)",
        "CREATE INDEX IF NOT EXISTS `index_tb_target_list_video_id_status` " +
            "ON `tb_target_list` (`video_id`, `status`)"
    )
}
