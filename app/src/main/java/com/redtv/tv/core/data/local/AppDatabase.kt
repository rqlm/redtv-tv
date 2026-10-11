package com.redtv.tv.core.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        VideoEntity::class,
        PlayLineEntity::class,
        WatchProgressEntity::class,
        SourceSiteEntity::class,
        TargetVideoEntity::class,
        SourceCursorEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao
    abstract fun playLineDao(): PlayLineDao
    abstract fun progressDao(): WatchProgressDao
    abstract fun sourceSiteDao(): SourceSiteDao
    abstract fun targetDao(): TargetDao
    abstract fun sourceCursorDao(): SourceCursorDao

    companion object {
        /**
         * 预置片库（975 部已审红色内容 + 105 条红线墓碑，已做过一次三项两同存量合并）。
         * 无 root 的真机推不进 run-as，首启空库又会触发在线采集，所以只能随 APK 分发。
         * 该文件的 room_master_table.identity_hash 必须与编译出的 schema 一致。
         *
         * 库文件名与 asset 文件名同一个：设置页「存储」按它算片库占用，别拆成两个常量各写一份。
         */
        const val DB_NAME = "redtv.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    .createFromAsset(DB_NAME)
                    // 刻意不开 fallbackToDestructiveMigration：设备端那一份片库是唯一副本，
                    // 真机无法回填。版本将来要升，就必须写 Migration；开了破坏性回退等于把"升级"变成"清库"。
                    .addMigrations(AppMigrations.V1_TO_V2)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
