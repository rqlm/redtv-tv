package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开机一次性校正存量分类：按"戏种优先、年代兜底"的口径把 58 条错归的剧挪回正确分类。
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

    /** 校正口径变了就 +1，让已经跑过的设备再来一轮（重跑幂等：改成同样的值不产生副作用） */
    private const val VERSION = 2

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
        Fix("愤怒的天使", "2009", "谍战"),

        /* 第二批：逐条读完整简介后判"戏种是否主导剧情"，同时清掉"战争标签抢判"留下的存量错归
         *（风起陇西 2022 原本在这里，v3 越界审查直接把它退库了，墓碑不需要改分类） */
        Fix("汉阳造", "2014", "革命历史"),          // 清末新军与辛亥兵工史
        Fix("十月围城", "2014", "革命历史"),        // 同盟会反清、护孙中山
        Fix("爸爸父亲爹", "2015", "谍战"),          // 宁五原入党后为获取情报与三位父亲周旋
        Fix("川西剿匪记", "2012", "解放战争"),      // 新中国诞生后的剿匪
        // 东北往事之江湖儿女 2012 / 龙之战 2017 原本在这里改判分类，v5、v6 简介全审直接退库了，墓碑不需要改分类
        Fix("红色", "2014", "谍战"),                // 1937 上海租界地下党与日寇角逐
        Fix("生死线", "2009", "谍战"),              // 主角真实身份是中共地下党员
        Fix("锋刃", "2014", "谍战"),                // 汪伪政权驻天津情报人员
        Fix("黑狐", "2011", "谍战"),                // 戴笠麾下代号"黑狐"的特工
        Fix("爱国者", "2018", "谍战"),              // 中共特工宋烟桥的秘密任务
        Fix("猜拳", "2015", "谍战"),                // 1941 锄奸计划，两名幸存地下党寻找彼此
        Fix("秘密图纸", "2009", "谍战"),            // 反特：特务组织派黑桃Q回大陆
        Fix("风云年代", "2016", "谍战"),            // 驻英武官传递雅尔塔密约与接收计划
        Fix("关中秘事", "2005", "谍战"),            // 日本特工劫国宝，各路人马争夺
        Fix("上海风云", "2004", "谍战"),            // 争夺"梅辛格计划"、躲避盖世太保
        Fix("烽火燃情", "2011", "革命历史"),        // 黔军官为红军伤员撤离提供便利，属苏区时期
        Fix("西安事变", "2007", "革命历史"),        // 1935 前后统战，不是抗战正面战场
        Fix("断箭", "2012", "抗战")                 // 1937 上海滩抗日，原判"革命历史"年代错位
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

    /** 抹掉记号，让下一次开机在这份库上重跑一遍（从 U 盘恢复片库时用） */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_DONE).apply()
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
