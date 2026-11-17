package com.redtv.tv.core.data.local

import android.content.Context
import android.os.Looper
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.redtv.tv.core.data.BuildConfig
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
    version = 4,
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
         * 数字口径出处：记忆 `project-red-theme-baseline` 的 v21 段。2026-11-06 用 sqlite3 实测对账：总 1345 / deleted=0 872 / 墓碑 473，逐字吻合。
         * 无 root 的真机推不进 run-as，首启空库又会触发在线采集，所以只能随 APK 分发。
         *
         * 该文件的 identity_hash 对应的是**它自己那份 schema 版本**（当前是 v1 指纹 e148e706…，等于 schemas/1.json），
         * 不是当前编译 schema 的指纹——开库后由 [AppMigrations] 的迁移链把它升到本 `version`，Room 在迁移收尾时重写指纹。
         * 真正必须成立的是：`user_version` 到本 `version` 之间每一步都有迁移覆盖，且指纹与该版本 schema JSON 自洽。
         * 这条不变量由 `PresetLibraryLineageTest` 守着；照旧说法去手改 asset 指纹，等于造一份“标着 v3、实际是 v1 表结构”的坏库。
         *
         * 库文件名与 asset 文件名同一个：设置页「存储」按它算片库占用，别拆成两个常量各写一份。
         */
        const val DB_NAME = "redtv.db"

        private const val TAG = "AppDatabase"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * 取库的唯一入口。换库与体检（[LibraryReadiness]）必须先于 Room 开库，这里等门闩：
         * 调用方都在 IO 上，按完整超时等满；主线程只等 [LibraryReadiness.MAIN_THREAD_AWAIT_MS]，
         * 用满就同样放行——放行语义两个线程一致，差别只在“最多卡多久”，
         * 目的是把主线程最坏阻塞从 30s 压到 ANR 线（5s）以内。
         * 主线程来取库仍然记 warning：那是启动链该修的调用点，不是这里放行。
         */
        fun getDatabase(context: Context): AppDatabase {
            val onMainThread = Looper.myLooper() == Looper.getMainLooper()
            assertNotOnMainThread(onMainThread, BuildConfig.DEBUG)
            val budgetMs = LibraryReadiness.awaitBudgetMs(onMainThread)
            if (onMainThread) {
                Log.w(TAG, "主线程上等待片库就绪：这里本不该在主线程取库，最多等 ${budgetMs}ms 后放行")
            }
            if (!LibraryReadiness.shared.await(budgetMs)) {
                Log.e(TAG, "片库自检 ${budgetMs / 1000}s 未完成，放行开库")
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
                        .addMigrations(AppMigrations.V1_TO_V2, AppMigrations.V2_TO_V3, AppMigrations.V3_TO_V4)
                        .build()
                }
            )
        }

        /**
         * 主线程取库的机器级断言（P2-5）。
         *
         * 三个 lazy/provider 取库点（RepositorySupport / CollectorService / TargetBackfillService）
         * 的首次触碰线程取决于调用方，源码级守卫无法静态证明。debug 构建下主线程取库直接抛，
         * 把潜在 ANR 变成当场可见的失败；release 保留 [LibraryReadiness.MAIN_THREAD_AWAIT_MS]
         * 的 2s 封顶 + warning，行为不变。纯函数形态，便于 JVM 单测直接断言。
         */
        internal fun assertNotOnMainThread(onMainThread: Boolean, debug: Boolean) {
            if (onMainThread && debug) {
                throw IllegalStateException(
                    "主线程取库：AppDatabase.getDatabase 必须在 IO 上调用。" +
                        "lazy/provider 取库点的首次触碰线程取决于调用方，请把调用方包进 withContext(Dispatchers.IO)"
                )
            }
        }
    }
}
