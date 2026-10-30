package com.redtv.tv.core.data.local

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.redtv.tv.core.data.LibraryReadiness

@Database(
    entities = [
        VideoEntity::class,
        PlayLineEntity::class,
        WatchProgressEntity::class,
        SourceSiteEntity::class,
        TargetVideoEntity::class,
        SourceCursorEntity::class
    ],
    version = 3,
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
         * 预置片库（共 1345 行：活 872 + 墓碑 473；活条目已审红色，墓碑含 v20 批的合成墓碑与 v21 批的 7 条人工判死，已做过存量合并）。
         * 数字口径出处：记忆 `project-red-theme-baseline` 的 v21 段。
         * 无 root 的真机推不进 run-as，首启空库又会触发在线采集，所以只能随 APK 分发。
         * 该文件的 room_master_table.identity_hash 必须与编译出的 schema 一致。
         *
         * 库文件名与 asset 文件名同一个：设置页「存储」按它算片库占用，别拆成两个常量各写一份。
         */
        const val DB_NAME = "redtv.db"

        private const val TAG = "AppDatabase"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * 取库的唯一入口。换库与体检（[LibraryReadiness]）必须先于 Room 开库，这里等门闩：
         * 调用方都在 IO 上，主线程若也来取库会记 warning——那是启动链该修的调用点，不是这里放行。
         */
        fun getDatabase(context: Context): AppDatabase {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                Log.w(TAG, "主线程上等待片库就绪：这里本不该在主线程取库")
            }
            if (!LibraryReadiness.shared.await(LibraryReadiness.DEFAULT_TIMEOUT_MS)) {
                Log.e(TAG, "片库自检 ${LibraryReadiness.DEFAULT_TIMEOUT_MS / 1000}s 未完成，放行开库")
            }
            return DoubleCheckedLocking.get(
                peek = { INSTANCE },
                publish = { INSTANCE = it },
                create = {
                    Room.databaseBuilder(
                        context.applicationContext,
                        AppDatabase::class.java,
                        DB_NAME
                    )
                        .createFromAsset(DB_NAME)
                        // 刻意不开 fallbackToDestructiveMigration：设备端那一份片库是唯一副本，
                        // 真机无法回填。版本将来要升，就必须写 Migration；开了破坏性回退等于把"升级"变成"清库"。
                        .addMigrations(AppMigrations.V1_TO_V2, AppMigrations.V2_TO_V3)
                        .build()
                }
            )
        }
    }
}
