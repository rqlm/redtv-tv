package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开机一次性清退"豆瓣类型标签里一个红色词都没有"的存量条目——红色底线优先于片单收录。
 *
 * 这 16 部都在豆瓣片单里，但类型标签只有爱情/喜剧/悬疑/犯罪/动作这类灰色标签，
 * CMS 侧又被当年的宽口径分类器放了进来。用户 2026-09-29 裁决：清退。
 *
 * 走墓碑而不是物理删：dedup_key 留着，采集端命中即永久拒绝，不会下轮又爬回来。
 * 覆盖升级不重拷 asset 片库，所以同一份表也写进了 asset 库，老设备靠这里补——按标题+年份定位，不认 id。
 */
object RedLinePurgeMigration {

    private const val TAG = "RedLinePurge"
    private const val PREFS = "library_purge"
    private const val KEY_DONE = "purged_version"

    /** 清退口径变了就 +1，让已经跑过的设备再来一轮（重跑幂等：墓碑行不再被选中） */
    private const val VERSION = 1

    internal data class Purge(val title: String, val year: String)

    /** 括号里是豆瓣类型标签，全部无任何红色标签 */
    internal val PURGES: List<Purge> = listOf(
        Purge("烽火佳人", "2013"),                 // 爱情
        Purge("民国奇探", "2020"),                 // 喜剧 / 悬疑
        Purge("警察遇到兵", "2010"),               // 喜剧 / 犯罪 / 悬疑 / 惊悚
        Purge("侦探成旭之千年迷局", "2008"),       // 悬疑 / 犯罪 / 冒险
        Purge("侦探成旭之龙城岁月", "2008"),       // 动作 / 爱情 / 悬疑
        Purge("追杀横路靖六", "2008"),             // 喜剧
        Purge("破局1950", "2020"),                 // 悬疑
        Purge("二号交通站", "2011"),               // 喜剧
        Purge("尖刀队", "2012"),                   // 动作
        Purge("青盲", "2012"),                     // 悬疑
        Purge("围屋里的桃花", "2008"),             // 爱情
        Purge("密战峨眉", "2012"),                 // 悬疑
        Purge("铜鼓密码", "2019"),                 // 动作 / 悬疑 / 冒险
        Purge("专列一号", "2011"),                 // 悬疑
        Purge("黎明追剿", "2011"),                 // 爱情
        Purge("铁血玫瑰", "2013")                  // 动作
    )

    internal data class Stats(val videos: Int, val lines: Int)

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val stats = runCatching {
            withContext(Dispatchers.IO) { applyPurges(AppDatabase.getDatabase(context)) }
        }.onFailure { Log.e(TAG, "清退失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(TAG, "红线清退完成：${stats.videos}/${PURGES.size} 部，软删线路 ${stats.lines} 条")
    }

    /** 线路跟着软删：只留墓碑会留下"有活线路的删片"，孤儿统计会失真 */
    internal suspend fun applyPurges(db: AppDatabase): Stats {
        var videos = 0
        var lines = 0
        db.withTransaction {
            val now = System.currentTimeMillis()
            for (purge in PURGES) {
                for (id in db.videoDao().getActiveIdsByTitleYear(purge.title, purge.year)) {
                    lines += db.playLineDao().softDeleteAllForVideo(id, now)
                    videos += db.videoDao().markTombstone(id, now)
                }
            }
        }
        return Stats(videos, lines)
    }
}
