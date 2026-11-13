package com.redtv.tv.core.data

import android.content.Context
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceSiteEntity
import com.redtv.tv.core.util.RedLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 数据初始化：首次启动时插入默认 CMS 订阅源
 */
object DataInitializer {

    /**
     * 内置源名册：从 [BuiltinSources.BUILTIN_SOURCES] 派生，单一常量源在 [BuiltinSources]。
     * 加新源改一处即可，[SiteRoleMigration.BACKUP_URLS] 也从同一名册派生。
     */
    internal val DEFAULT_SOURCES: List<SourceSiteEntity> = BuiltinSources.BUILTIN_SOURCES.map {
        SourceSiteEntity(
            name = it.name,
            apiUrl = it.apiUrl,
            type = 0,
            status = 1,
            role = it.role
        )
    }

    /**
     * 按地址判缺：返回名册里全表还没有的源。地址比对 trim+小写，与 SourceSiteRules 的查重口径一致。
     * 注意入参要传全表地址（含停用行），不是活跃源——理由见 SourceSiteDao.getAllApiUrls。
     */
    internal fun missingSources(existingUrls: Collection<String>): List<SourceSiteEntity> {
        val have = existingUrls.mapTo(HashSet()) { it.trim().lowercase() }
        return DEFAULT_SOURCES.filter { it.apiUrl.trim().lowercase() !in have }
    }

    /**
     * 初始化默认数据：名册里没有的源按地址补种，片库是空的就补采。
     *
     * 补种按"全表已有地址"判缺、每次启动都跑：名册以后加新源，老设备升上来自动拿到；
     * 已有的（含被用户停用的）一个不碰。不设"已补种"标记——片库恢复是整文件替换，
     * 任何标记都无从和替换后的库内容核对。
     *
     * 补采与补种分开是因为"源在、库里没片"是真实会出现的残局（首启断网采失败、
     * 片库被清退空、恢复进来的库没有条目）。老代码只在"没有源"时补种，
     * 于是首页催重试用一条纯采集也救不回来——补种和补采必须各自能被这一函数重新触发。
     */
    suspend fun initialize(context: Context) = withContext(Dispatchers.IO) {
        RedLogger.i("DataInitializer", "开始数据初始化")
        val db = AppDatabase.getDatabase(context)
        val existingSources = db.sourceSiteDao().getAllActive()
        RedLogger.d("DataInitializer", "现有活跃源数量: ${existingSources.size}")

        /* 判缺与补种同一事务：tb_source_site 没有唯一索引，读与写之间被设置页插一行就会补出重复地址 */
        db.withTransaction {
            val seeded = missingSources(db.sourceSiteDao().getAllApiUrls())
            if (seeded.isNotEmpty()) {
                RedLogger.i("DataInitializer", "补种内置源 ${seeded.size} 个: ${seeded.joinToString("、") { it.name }}")
                db.sourceSiteDao().insertAll(seeded)
            }
        }

        val videoCount = db.videoDao().countActive()
        if (existingSources.isNotEmpty() && videoCount > 0) {
            RedLogger.i("DataInitializer", "数据库已有数据，跳过初始化")
            return@withContext
        }

        // 触发全量采集（首启、或片库为空待补）：经 CollectorPort 端口取用，不直连采集实现
        RedLogger.i("DataInitializer", "开始全量采集... 当前片库活片数: $videoCount")
        val result = SpiderPorts.collector.collectAll(context)

        // 逐源异常在采集内部已吞掉，这里只看总账：error 非空说明这轮没成，别报"完成"骗自己
        when {
            // 首启装不进一段的预算：断点已落盘、下一段已排上，这里既不报"完成"也不报"失败"
            result.paused -> RedLogger.i(
                "DataInitializer",
                "首次采集跑完一段就收了（${result.newVideos} 新视频, ${result.newLines} 新线路），剩下的由下一段从断点续采"
            )
            result.error != null -> RedLogger.w("DataInitializer", "首次采集未成功: ${result.error}")
            // 部分源挂了就按部分源报：首启日志里写"完成"会把缺片库这件事藏到下一次人工排查
            result.verdict == CollectReportVerdict.PARTIAL -> RedLogger.w(
                "DataInitializer",
                "首次采集只成了一半[${result.verdict}]: ${result.newVideos} 新视频, ${result.newLines} 新线路" +
                    (result.siteSummary?.let { " → $it" } ?: "")
            )
            result.verdict == CollectReportVerdict.ALL_FAILED -> RedLogger.w(
                "DataInitializer",
                "首次采集所有源都没跑通，片库要靠首页重试补齐"
            )
            else -> RedLogger.i(
                "DataInitializer",
                "在线采集完成[${result.verdict}]: ${result.newVideos} 新视频, ${result.newLines} 新线路"
            )
        }

        // 验证数据是否真的插入
        RedLogger.i("DataInitializer", "当前数据库视频总数: ${db.videoDao().countActive()}")
    }
}
