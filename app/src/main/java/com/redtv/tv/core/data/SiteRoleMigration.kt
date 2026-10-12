package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.SourceSiteEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开机一次性标定内置源的主/备角色：SRC-6 按 SRC-5 四维重排裁定——
 * 同内容圈只留一个主源（极速/暴风/樱花），其余 16 站标 role=1（备用源）。
 *
 * 备用源的线路只在这部片没有任何主源线路时才顶上（两段排序在 PlayLineDao.getCandidates），
 * 采集完全不受影响：19 站照采，标备只让线路排序让位，不改采不采。
 *
 * 老设备的源行在 SRC-7b 补种时就全种上了（role 全 0），名册后来改 role 不会回灌到库，
 * 只能靠这里按地址补标。按地址匹配（trim+小写归一，与补种判缺同口径），不认 id；
 * 匹配不到的行（用户改过地址的）保持原样，宁可不动也不误标。
 */
object SiteRoleMigration {

    private const val TAG = "SiteRole"
    private const val PREFS = "site_role"
    private const val KEY_DONE = "role_version"

    /** 口径变了就 +1，让已经标过的设备再来一轮（重跑幂等：标成同样的值不产生副作用） */
    private const val VERSION = 1

    /**
     * 16 站备源（名册其余 3 站=主源）。地址口径与 DataInitializer.DEFAULT_SOURCES 完全一致，
     * 手抄防错由 SiteRoleMigrationTest 与名册交叉钉住。
     */
    internal val BACKUP_URLS: List<String> = listOf(
        "https://api.apibdzy.com/api.php/provide/vod/",             // 百度源
        "https://hhzyapi.com/api.php/provide/vod/",                 // 火狐源
        "https://cj.ffzyapi.com/api.php/provide/vod/",              // 至臻非凡
        "https://caiji.dyttzyapi.com/api.php/provide/vod/",         // 天堂源
        "https://cj.lziapi.com/api.php/provide/vod/",               // 量子源
        "https://caiji.maotaizy.cc/api.php/provide/vod/",           // 茅台源
        "https://suoniapi.com/api.php/provide/vod/",                // 索尼源
        "https://api.zuidapi.com/api.php/provide/vod/",             // 最大源
        "https://sdzyapi.com/api.php/provide/vod/",                 // 闪电源
        "https://api.wujinapi.me/api.php/provide/vod/",             // 无尽源
        "https://jinyingzy.com/api.php/provide/vod/",               // 金鹰源
        "https://api.guangsuapi.com/api.php/provide/vod/",          // 光速源
        "https://hongniuzy2.com/api.php/provide/vod/",              // 红牛源
        "https://www.huyaapi.com/api.php/provide/vod/from/hym3u8",  // 虎牙源
        "https://www.mdzyapi.com/api.php/provide/vod/",             // 魔都源
        "https://tyyszy.com/api.php/provide/vod/"                   // 天涯源
    )

    /** 归一后的备源地址集合：trim+小写，与补种判缺（DataInitializer.missingSources）同口径 */
    private val BACKUP_TARGETS: Set<String> = BACKUP_URLS.mapTo(HashSet()) { it.trim().lowercase() }

    /**
     * 选出要标 role=1 的行：地址归一命中备源、且还没标过的。
     * 用户自建源（不在名册）、主源、已标行都不动——宁可不动也不误标。
     */
    internal fun selectBackupIds(rows: List<SourceSiteEntity>): List<Long> =
        rows.filter { it.apiUrl.trim().lowercase() in BACKUP_TARGETS && it.role != 1 }.map { it.id }

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val updated = runCatching {
            withContext(Dispatchers.IO) { applyRoles(AppDatabase.getDatabase(context)) }
        }.onFailure { Log.e(TAG, "站点角色标定失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(TAG, "站点角色标定完成：$updated 行标为备用源（名册共 ${BACKUP_URLS.size} 站）")
    }

    /** 抹掉记号，让下一次开机在这份库上重跑一遍（从 U 盘恢复片库时用） */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_DONE).apply()
    }

    /**
     * 把备源地址在库里对应的行标成 role=1，返回实际改动的行数。
     * 库里没有的地址（用户改过/删过的）自然跳过；已停用的行也一起标——
     * 停用行不参与播放，标了无副作用，将来用户重新启用时角色已经是对的。
     */
    suspend fun applyRoles(db: AppDatabase): Int {
        val targets = BACKUP_URLS.mapTo(HashSet()) { it.trim().lowercase() }
        var updated = 0
        db.withTransaction {
            val ids = db.sourceSiteDao().getAll()
                .filter { it.apiUrl.trim().lowercase() in targets && it.role != 1 }
                .map { it.id }
            if (ids.isNotEmpty()) updated = db.sourceSiteDao().markAsBackup(ids)
        }
        return updated
    }
}
