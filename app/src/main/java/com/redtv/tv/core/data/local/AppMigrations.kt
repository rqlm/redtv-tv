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
}
