package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceSiteEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 数据初始化：首次启动时插入默认 CMS 订阅源
 */
object DataInitializer {

    private val DEFAULT_SOURCES = listOf(
        SourceSiteEntity(
            name = "百度资源",
            apiUrl = "https://api.apibdzy.com/api.php/provide/vod/",
            type = 0,
            status = 1
        ),
        SourceSiteEntity(
            name = "火狐资源",
            apiUrl = "https://hhzyapi.com/api.php/provide/vod/",
            type = 0,
            status = 1
        ),
        SourceSiteEntity(
            name = "至臻非凡",
            apiUrl = "https://cj.ffzyapi.com/api.php/provide/vod/",
            type = 0,
            status = 1
        ),
        // 2026-09-23 覆盖率评估接入：片单未命中 241 部中两源合计可回 101 部（https 实测可用）
        SourceSiteEntity(
            name = "天堂资源",
            apiUrl = "https://caiji.dyttzyapi.com/api.php/provide/vod/",
            type = 0,
            status = 1
        ),
        SourceSiteEntity(
            name = "量子资源",
            apiUrl = "https://cj.lziapi.com/api.php/provide/vod/",
            type = 0,
            status = 1
        )
    )

    /**
     * 初始化默认数据（仅在数据库为空时执行）
     */
    suspend fun initialize(context: Context) = withContext(Dispatchers.IO) {
        android.util.Log.i("DataInitializer", "开始数据初始化")
        val db = AppDatabase.getDatabase(context)
        val existingSources = db.sourceSiteDao().getAllActive()
        android.util.Log.d("DataInitializer", "现有活跃源数量: ${existingSources.size}")

        if (existingSources.isEmpty()) {
            // 尝试从 assets 预加载数据
            val preloaded = DatabasePreloader.preloadIfEmpty(context)
            android.util.Log.d("DataInitializer", "预加载结果: $preloaded")

            if (!preloaded) {
                // 无预打包数据，插入默认 CMS 源并在线采集
                android.util.Log.i("DataInitializer", "插入默认 CMS 源")
                db.sourceSiteDao().insertAll(DEFAULT_SOURCES)

                // 触发首次全量采集
                android.util.Log.i("DataInitializer", "开始全量采集...")
                val collector = com.redtv.tv.core.spider.CollectorService(context)
                val result = collector.collectAll()

                android.util.Log.i("DataInitializer", "在线采集完成: ${result.newVideos} 新视频, ${result.newLines} 新线路")
                
                // 验证数据是否真的插入
                val videoCount = db.videoDao().countActive()
                android.util.Log.i("DataInitializer", "当前数据库视频总数: $videoCount")
            } else {
                android.util.Log.i("DataInitializer", "预加载数据完成")
            }
        } else {
            android.util.Log.i("DataInitializer", "数据库已有数据，跳过初始化")
        }
    }
}
