package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 红线清退的落地与回滚：豆瓣类型标签里一个红色词都没有的存量条目退库，误退的再按简介证据捞回。
 *
 * 判据走过三步：v1 只看"类型标签全灰"就退了 16 部；用户随后给了带**全量剧情简介**的总表，
 * 重判发现其中 8 部简介里满是日军/八路军/特高课这类硬信号——标签灰只是因为豆瓣没人给它打战争标签。
 * 于是 v2 把这 8 部退回，其余 8 部（民国探案、悬疑年代戏、只有"革命"一个孤词）维持清退。
 * v3 又对预置库过了一遍简介全量审，捞出 3 部标签带着红色词、简介里却半点战争背景都没有的越界剧。
 *
 * 走墓碑而不是物理删：dedup_key 还在，采集端命中即永久拒绝，不会下轮又爬回来。
 * 覆盖升级不重拷 asset 片库，所以同一份表也写进了 asset 库，老设备靠这里补——按标题+年份定位，不认 id。
 */
object RedLinePurgeMigration {

    private const val TAG = "RedLinePurge"
    private const val PREFS = "library_purge"
    private const val KEY_DONE = "purged_version"

    /** 口径变了就 +1，让已经跑过的设备再来一轮（重跑幂等：退的已退、回的已回） */
    private const val VERSION = 3

    internal data class Entry(val title: String, val year: String)

    /** 维持清退：简介里也挑不出红色信号（括号是豆瓣类型标签） */
    internal val PURGES: List<Entry> = listOf(
        Entry("烽火佳人", "2013"),                 // 爱情——清末民初贵族女性婚恋，只有一个"革命"孤词
        Entry("民国奇探", "2020"),                 // 喜剧 / 悬疑——民国探案
        Entry("警察遇到兵", "2010"),               // 喜剧 / 犯罪 / 悬疑 / 惊悚
        Entry("侦探成旭之千年迷局", "2008"),       // 悬疑 / 犯罪 / 冒险——日本"风魔家族忍者"，非抗战
        Entry("侦探成旭之龙城岁月", "2008"),       // 动作 / 爱情 / 悬疑——三十年代兄弟情仇
        Entry("围屋里的桃花", "2008"),             // 爱情——围屋家族情感，红军只是背景一句
        Entry("专列一号", "2011"),                 // 悬疑——1949 专家专列护卫
        Entry("黎明追剿", "2011"),                 // 爱情——解放前潜伏线，主线是情仇

        /* v3：预置库简介全量审。这 3 部的分类是豆瓣类型标签兜底猜出来的，通读简介没有一场仗、没有一个敌方实体 */
        Entry("风起洛阳", "2021"),                 // 悬疑——盛唐神都悬案，"春秋道"是内部谋反组织
        Entry("风起陇西", "2022"),                 // 谍战——三国魏蜀情报战，无抗日战争背景
        Entry("狂飙", "2023")                      // 犯罪——当代扫黑，与革命战争年代无关
    )

    /** v1 误退、按总表简介证据捞回：敌人实体词与战争年代主线都在 */
    internal val RESTORES: List<Entry> = listOf(
        Entry("追杀横路靖六", "2008"),             // 1944 冀中、日军、鬼子、伪军、八路军、沦陷
        Entry("二号交通站", "2011"),               // 1943 敌后战场、抗日根据地、八路军
        Entry("铁血玫瑰", "2013"),                 // 抗战上海孤岛、日军、特高课、中共地下党
        Entry("密战峨眉", "2012"),                 // 抗战时期日军夺国宝
        Entry("青盲", "2012"),                     // 八年抗战后国共内战，情报/特务/潜伏
        Entry("破局1950", "2020"),                 // 抗美援朝、国民党特务"春雷计划"
        Entry("尖刀队", "2012"),                   // 解放战争华东野战军特别行动队
        Entry("铜鼓密码", "2019")                  // 日本间谍、抗日、护宝
    )

    internal data class Stats(val purged: Int, val restored: Int, val linesDropped: Int, val linesRestored: Int)

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val stats = runCatching {
            withContext(Dispatchers.IO) { apply(AppDatabase.getDatabase(context)) }
        }.onFailure { Log.e(TAG, "红线清退迁移失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(
            TAG,
            "红线清退迁移完成(v$VERSION)：本轮回退 ${stats.restored} 部（线路 +${stats.linesRestored}），" +
                "本轮清退 ${stats.purged} 部（线路 -${stats.linesDropped}）；" +
                "表内共 ${PURGES.size} 退 / ${RESTORES.size} 回，已在库外的不重复计"
        )
    }

    /** 先回后退：回滚要按墓碑行身上的时间戳认领线路，晚一步会被本轮软删覆盖掉口径 */
    internal suspend fun apply(db: AppDatabase): Stats {
        var purged = 0
        var restored = 0
        var linesDropped = 0
        var linesRestored = 0
        db.withTransaction {
            val now = System.currentTimeMillis()
            for (entry in RESTORES) {
                for (tomb in db.videoDao().getTombstonesByTitleYear(entry.title, entry.year)) {
                    linesRestored += db.playLineDao().restoreLinesPurgedAt(tomb.id, tomb.purgedAt, now)
                    restored += db.videoDao().restoreFromTombstone(tomb.id, now)
                }
            }
            for (entry in PURGES) {
                for (id in db.videoDao().getActiveIdsByTitleYear(entry.title, entry.year)) {
                    linesDropped += db.playLineDao().softDeleteAllForVideo(id, now)
                    purged += db.videoDao().markTombstone(id, now)
                }
            }
        }
        return Stats(purged, restored, linesDropped, linesRestored)
    }
}
