package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 换掉 26 张"看着全黑"的封面：库里没有 bug，是源站海报本身就暗（最暗的《激战江南》亮度 17.1/255）。
 *
 * 亮度尺是 PowerShell System.Drawing 的 12×12 采样，对 880 张活条目封面全量跑过一遍，
 * lum < 45 的 40 部里能救回 26 部。三条来路都试过：
 * - 跨站回源换 vod_pic：59 张候选逐张量过，亮度与现用**完全相同**（CMS 站直接复制豆瓣海报），收益 0；
 * - 豆瓣官方海报：只有《归鸿》《梅花红桃》两张真的更亮。《告密者》的豆瓣条目是 Rachel Weisz 的
 *   同名电影，海报拿错了片，已否——**同名异物在海报这一层同样存在**；
 * - 豆瓣用户上传图册（m.douban.com rexxar photos API）：唯一有货的来源，24 部靠它。
 *
 * 图册是网友上传的，放错片、带第三方站点水印、是开机仪式现代装照、是烧了字幕的截图，都有可能，
 * 所以 26 张全部逐张目检过（拼版对照现用封面），据此否掉《传奇之王》《前夜》《飞虎神鹰》三部——
 * 它们要么只有带水印的图，要么只剩现代装照。公益片库宁可留着暗封面，也不能上错海报。
 *
 * 图打进 assets/covers/，文件名用**预置库的 video id**（设备自采的 id 与它无关，但迁移按标题+年份
 * 写入的是同一个文件名字符串，所以不冲突）。用户裁决走 assets 而不是"存豆瓣 URL + 加 Referer 头"：
 * 豆瓣图床无 Referer 一律 418，外链一旦反制升级，老人设备上就退回灰底。
 *
 * 覆盖升级不会重拷 asset 片库，所以同一份表也写进了 asset 库（新装即得），老设备靠这里补。
 */
object CoverFixMigration {

    private const val TAG = "CoverFix"
    private const val PREFS = "library_cover"
    private const val KEY_DONE = "fixed_version"

    /** 换图口径变了就 +1，让已经跑过的设备再来一轮（重跑幂等：写同一个文件名没有副作用） */
    private const val VERSION = 1

    /** 图片在 assets 下的目录，与 build.gradle 的 assets 打包路径一致 */
    const val ASSET_DIR = "covers"

    /** Coil 认这个形态：scheme=file 且首段路径是 android_asset（见 coil.util.isAssetUri） */
    fun assetUri(fileName: String) = "file:///android_asset/$ASSET_DIR/$fileName"

    internal data class Fix(val title: String, val year: String, val file: String)

    /** 亮度 现用→换后；来源除标注的两张官方海报外都是豆瓣用户上传图册 */
    internal val FIXES: List<Fix> = listOf(
        Fix("虎刺红", "2013", "40.jpg"),           // 36.6→116.3
        Fix("渗透", "2013", "57.jpg"),             // 43.2→97.2
        Fix("生死钟声", "2011", "93.jpg"),          // 42.0→87.1
        Fix("黄金密码", "2011", "126.jpg"),         // 35.5→138.9
        Fix("悬崖", "2012", "131.jpg"),             // 31.7→91.8
        Fix("旗袍", "2010", "136.jpg"),             // 39.0→142.9
        Fix("暗算", "2006", "148.jpg"),             // 30.2→137.0
        Fix("黎明前的暗战", "2011", "166.jpg"),      // 39.5→82.4
        Fix("迷局1931", "2013", "183.jpg"),         // 42.4→151.3
        Fix("红色通道", "2014", "192.jpg"),          // 36.0→53.2
        Fix("冷风暴", "2012", "224.jpg"),           // 39.7→109.7
        Fix("风云年代", "2016", "263.jpg"),          // 43.8→114.0
        Fix("烽火铁骑", "2013", "321.jpg"),          // 43.4→154.3
        Fix("激战江南", "2011", "373.jpg"),          // 17.1→153.6
        Fix("东北抗日联军", "2015", "400.jpg"),       // 42.7→119.3
        Fix("胜算", "2020", "529.jpg"),             // 28.8→89.9
        Fix("父亲的身份", "2016", "547.jpg"),         // 27.3→80.4
        Fix("风声", "2020", "623.jpg"),             // 30.5→104.8
        Fix("香格里拉", "2011", "650.jpg"),          // 44.5→132.9
        Fix("叛逆者", "2021", "703.jpg"),            // 35.0→134.8
        Fix("归鸿", "2019", "725.jpg"),             // 43.5→103.8 官方海报（现用那张其实是《一碗沧桑》）
        Fix("梅花红桃", "2023", "842.jpg"),          // 42.4→64.2 官方海报
        Fix("孤舟", "2024", "853.jpg"),             // 42.7→126.6
        Fix("狐步谍影", "2008", "878.jpg"),          // 32.9→83.7
        Fix("翡翠凤凰", "2009", "1004.jpg"),         // 43.0→105.2
        Fix("螳螂", "2011", "1094.jpg")             // 37.0→100.8
    )

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val updated = runCatching {
            withContext(Dispatchers.IO) { applyCovers(AppDatabase.getDatabase(context)) }
        }.onFailure { Log.e(TAG, "封面替换失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(TAG, "封面替换完成：$updated/${FIXES.size} 张")
    }

    /** 抹掉记号，让下一次开机在这份库上重跑一遍（从 U 盘恢复片库时用） */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_DONE).apply()
    }

    /** 返回实际改动的行数：库里没有的条目（老设备未采到）自然跳过 */
    suspend fun applyCovers(db: AppDatabase): Int {
        var updated = 0
        db.withTransaction {
            for (fix in FIXES) {
                updated += db.videoDao().updateCoverByTitleYear(fix.title, fix.year, assetUri(fix.file))
            }
        }
        return updated
    }
}
