package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开机一次性校正存量分类：按"戏种优先、年代兜底"的口径把 38 条错归的剧挪回正确分类。
 *
 * 依据是豆瓣第二片单的详情表（集数/类型/剧情简介），CMS 源的 type_name 在预置库里全空，
 * 只能靠外部基准复核。改的是显示归属，不删片、不动线路。
 *
 * 覆盖升级不会重拷 asset 片库，所以同一份表也写进了 asset 库（新装即得），
 * 老设备靠这里补——按标题+年份定位，不认 id。
 */
object CategoryFixMigration {

    private const val TAG = "CategoryFix"
    private const val PREFS = "library_category"
    private const val KEY_DONE = "fixed_version"

    /** 校正口径变了就 +1，让已经跑过的设备再来一轮 */
    private const val VERSION = 1

    internal data class Fix(val title: String, val year: String, val category: String)

    /** 潜伏/借枪/麻雀 这类"抗战年代的谍战戏"归戏种；我的团长我的团/顺溜/沂蒙 这类按年代归抗战 */
    internal val FIXES: List<Fix> = listOf(
        Fix("我的团长我的团", "2009", "抗战"),
        Fix("悬崖", "2012", "谍战"),
        Fix("和平饭店", "2018", "谍战"),
        Fix("一触即发", "2012", "谍战"),
        Fix("红高粱", "2014", "抗战"),
        Fix("火线三兄弟", "2013", "谍战"),
        Fix("我的兄弟叫顺溜", "2009", "抗战"),
        Fix("借枪", "2011", "谍战"),
        Fix("战旗", "2012", "抗战"),
        Fix("王大花的革命生涯", "2015", "谍战"),
        Fix("沂蒙", "2009", "抗战"),
        Fix("玉碎", "2006", "抗战"),
        Fix("天字一号", "2007", "谍战"),
        Fix("英雄无名", "2008", "谍战"),
        Fix("特殊争夺", "2009", "谍战"),
        Fix("麻雀", "2016", "谍战"),
        Fix("永不消逝的电波", "2010", "谍战"),
        Fix("敌营十八年2", "2009", "谍战"),
        Fix("圣堂风云", "2010", "谍战"),
        Fix("风云传奇", "2011", "谍战"),
        Fix("零下三十八度", "2013", "抗战"),
        Fix("特殊使命", "2007", "谍战"),
        Fix("兄弟门", "2008", "抗战"),
        Fix("小楼又东风", "2018", "谍战"),
        Fix("智者无敌", "2011", "谍战"),
        Fix("孤岛飞鹰", "2012", "抗战"),
        Fix("决战南京", "2010", "谍战"),
        Fix("代号021", "2005", "谍战"),
        Fix("毕业歌", "2015", "抗战"),
        Fix("我的绝密生涯", "2014", "谍战"),
        Fix("军医", "2009", "抗战"),
        Fix("江城令", "2009", "谍战"),
        Fix("惊天阴谋", "2009", "谍战"),
        Fix("等到胜利那一天", "2010", "谍战"),
        Fix("海狼行动", "2008", "谍战"),
        Fix("连环套", "2012", "谍战"),
        Fix("密查", "2018", "谍战"),
        Fix("愤怒的天使", "2009", "谍战")
    )

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val updated = runCatching {
            withContext(Dispatchers.IO) { applyFixes(AppDatabase.getDatabase(context)) }
        }.onFailure { Log.e(TAG, "分类校正失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(TAG, "分类校正完成：$updated/${FIXES.size} 条")
    }

    /** 返回实际改动的行数：库里没有的条目（老设备未采到）自然跳过 */
    suspend fun applyFixes(db: AppDatabase): Int {
        var updated = 0
        db.withTransaction {
            for (fix in FIXES) updated += db.videoDao().updateCategoryByTitleYear(fix.title, fix.year, fix.category)
        }
        return updated
    }
}
