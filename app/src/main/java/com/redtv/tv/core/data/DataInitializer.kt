package com.redtv.tv.core.data

import android.content.Context
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceSiteEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 数据初始化：首次启动时插入默认 CMS 订阅源
 */
object DataInitializer {

    /**
     * 内置源名册。2026-10-11 按 cms-direct.json（19 站逐站实测）与本机同日串行复测后定为 19 站：
     * 5 站与在册源同后端不重复接入——量子(lzizy1)≈cj.lziapi、非凡(api.ffzyapi)≈cj.ffzyapi 复测同族页
     * pagecount/total/首条标题全同，火狐/电影天堂/百度地址原样一致；其余 14 站新增。
     * 搜索可用性（其中 6 站 wd= 不可用）不参与收不收的判定：不以"不支持搜索"失败接口。
     *
     * 主/备按 SRC-6（SRC-5 四维重排裁定）：主源=极速/暴风/樱花（各守一个内容圈），
     * 其余 16 站 role=1 备用——线路只在主源无覆盖时才顶上。老设备存量行由 SiteRoleMigration 补标。
     */
    internal val DEFAULT_SOURCES = listOf(
        SourceSiteEntity(
            name = "百度资源",
            apiUrl = "https://api.apibdzy.com/api.php/provide/vod/",
            type = 0,
            status = 1,
            role = 1
        ),
        SourceSiteEntity(
            name = "火狐资源",
            apiUrl = "https://hhzyapi.com/api.php/provide/vod/",
            type = 0,
            status = 1,
            role = 1
        ),
        SourceSiteEntity(
            name = "至臻非凡",
            apiUrl = "https://cj.ffzyapi.com/api.php/provide/vod/",
            type = 0,
            status = 1,
            role = 1
        ),
        // 2026-09-23 覆盖率评估接入：片单未命中 241 部中两源合计可回 101 部（https 实测可用）
        SourceSiteEntity(
            name = "天堂资源",
            apiUrl = "https://caiji.dyttzyapi.com/api.php/provide/vod/",
            type = 0,
            status = 1,
            role = 1
        ),
        SourceSiteEntity(
            name = "量子资源",
            apiUrl = "https://cj.lziapi.com/api.php/provide/vod/",
            type = 0,
            status = 1,
            role = 1
        ),
        // 2026-10-11 cms-direct.json 接入的 14 站（全 https、ac=list 与族分类 videolist 逐一复测过）
        SourceSiteEntity(name = "暴风资源", apiUrl = "https://bfzyapi.com/api.php/provide/vod/", type = 0, status = 1),
        SourceSiteEntity(name = "茅台资源", apiUrl = "https://caiji.maotaizy.cc/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "索尼资源", apiUrl = "https://suoniapi.com/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "最大资源", apiUrl = "https://api.zuidapi.com/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "闪电资源", apiUrl = "https://sdzyapi.com/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "无尽资源", apiUrl = "https://api.wujinapi.me/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "金鹰资源", apiUrl = "https://jinyingzy.com/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "光速资源", apiUrl = "https://api.guangsuapi.com/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "红牛资源", apiUrl = "https://hongniuzy2.com/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "虎牙资源", apiUrl = "https://www.huyaapi.com/api.php/provide/vod/from/hym3u8", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "极速资源", apiUrl = "https://jszyapi.com/api.php/provide/vod/", type = 0, status = 1),
        SourceSiteEntity(name = "樱花资源", apiUrl = "https://m3u8.apiyhzy.com/api.php/provide/vod/", type = 0, status = 1),
        SourceSiteEntity(name = "魔都资源", apiUrl = "https://www.mdzyapi.com/api.php/provide/vod/", type = 0, status = 1, role = 1),
        SourceSiteEntity(name = "天涯资源", apiUrl = "https://tyyszy.com/api.php/provide/vod/", type = 0, status = 1, role = 1)
    )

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
        android.util.Log.i("DataInitializer", "开始数据初始化")
        val db = AppDatabase.getDatabase(context)
        val existingSources = db.sourceSiteDao().getAllActive()
        android.util.Log.d("DataInitializer", "现有活跃源数量: ${existingSources.size}")

        /* 判缺与补种同一事务：tb_source_site 没有唯一索引，读与写之间被设置页插一行就会补出重复地址 */
        db.withTransaction {
            val seeded = missingSources(db.sourceSiteDao().getAllApiUrls())
            if (seeded.isNotEmpty()) {
                android.util.Log.i("DataInitializer", "补种内置源 ${seeded.size} 个: ${seeded.joinToString("、") { it.name }}")
                db.sourceSiteDao().insertAll(seeded)
            }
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
