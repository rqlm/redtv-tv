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
     * 初始化默认数据：没有源就补种源，片库是空的就补采。
     *
     * 两条判据分开是因为"源在、库里没片"是真实会出现的残局（首启断网采失败、
     * 片库被清退空、恢复进来的库没有条目）。老代码只在"没有源"时采集，
     * 于是首页催重试用一条纯采集也救不回来——补种和补采必须各自能被这一函数重新触发。
     */
    suspend fun initialize(context: Context) = withContext(Dispatchers.IO) {
        android.util.Log.i("DataInitializer", "开始数据初始化")
        val db = AppDatabase.getDatabase(context)
        val existingSources = db.sourceSiteDao().getAllActive()
        android.util.Log.d("DataInitializer", "现有活跃源数量: ${existingSources.size}")

        if (existingSources.isEmpty()) {
            android.util.Log.i("DataInitializer", "插入默认 CMS 源")
            db.sourceSiteDao().insertAll(DEFAULT_SOURCES)
        }

        val videoCount = db.videoDao().countActive()
        if (existingSources.isNotEmpty() && videoCount > 0) {
            android.util.Log.i("DataInitializer", "数据库已有数据，跳过初始化")
            return@withContext
        }

        // 触发全量采集（首启、或片库为空待补）
        android.util.Log.i("DataInitializer", "开始全量采集... 当前片库活片数: $videoCount")
        val collector = com.redtv.tv.core.spider.CollectorService(context)
        val result = collector.collectAll()

        // 逐源异常在 collectAll 内部已吞掉，这里只看总账：error 非空说明这轮没成，别报"完成"骗自己
        when {
            // 首启装不进一段的预算：断点已落盘、下一段已排上，这里既不报"完成"也不报"失败"
            result.pausedCursor != null -> android.util.Log.i(
                "DataInitializer",
                "首次采集跑完一段就收了（${result.newVideos} 新视频, ${result.newLines} 新线路），剩下的由下一段从断点续采"
            )
            result.error != null -> android.util.Log.w("DataInitializer", "首次采集未成功: ${result.error}")
            // 部分源挂了就按部分源报：首启日志里写"完成"会把缺片库这件事藏到下一次人工排查
            result.verdict == com.redtv.tv.core.spider.CollectVerdict.PARTIAL -> android.util.Log.w(
                "DataInitializer",
                "首次采集只成了一半[${result.verdict}]: ${result.newVideos} 新视频, ${result.newLines} 新线路" +
                    (com.redtv.tv.core.spider.CollectOutcome.summary(result.siteOutcomes)?.let { " → $it" } ?: "")
            )
            result.verdict == com.redtv.tv.core.spider.CollectVerdict.ALL_FAILED -> android.util.Log.w(
                "DataInitializer",
                "首次采集所有源都没跑通，片库要靠首页重试补齐"
            )
            else -> android.util.Log.i(
                "DataInitializer",
                "在线采集完成[${result.verdict}]: ${result.newVideos} 新视频, ${result.newLines} 新线路"
            )
        }

        // 验证数据是否真的插入
        android.util.Log.i("DataInitializer", "当前数据库视频总数: ${db.videoDao().countActive()}")
    }
}
