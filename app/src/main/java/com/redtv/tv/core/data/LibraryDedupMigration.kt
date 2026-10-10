package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.data.local.DedupVideoRow
import com.redtv.tv.core.data.local.VideoLineStat
import com.redtv.tv.core.spider.VideoNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开机一次性把存量"三项两同"重复并成一条。
 *
 * 覆盖升级不会重拷 asset 片库（createFromAsset 只在库文件不存在时生效），
 * 所以老设备只能靠这里补——否则同一部剧挂着两个年份，用户要翻两处才找得全线路。
 */
object LibraryDedupMigration {

    private const val TAG = "LibraryDedup"
    private const val PREFS = "library_dedup"
    private const val KEY_DONE = "merged_version"

    /**
     * 合并口径变了就 +1，让已经跑过的设备再来一轮。
     *
     * 3：一次性守卫挡不住"迁移跑完之后采集才造出来的重复"——《征途2026》是设备在合并完成后
     * 自采的，点名表虽有规则但永不重跑。并成墓碑后 dedup_key 还在，采集端命中即拒收，不会再长回来。
     */
    private const val VERSION = 3

    /**
     * 三项两同点名补不上的重复：源站把年份拼进剧名（百度源惯于"征途2026"），
     * 归一剧名不同、简介又被各家截成不同长度，判重只能命中"同年"一项。
     * 保留方取片名干净的那条，脏名行并入后留墓碑，线路不丢。
     */
    internal data class Alias(val loserTitle: String, val keeperTitle: String)

    internal val ALIASES = listOf(Alias("征途2026", "征途"))

    data class Stats(
        val groups: Int = 0,
        val movedLines: Int = 0,
        val droppedLines: Int = 0,
        val replicatedLines: Int = 0,
        val tombstones: Int = 0
    )

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_DONE, 0) >= VERSION) return
        val stats = runCatching {
            withContext(Dispatchers.IO) { merge(AppDatabase.getDatabase(context)) }
        }.onFailure { Log.e(TAG, "片库合并失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putInt(KEY_DONE, VERSION).apply()
        Log.i(TAG, "片库合并完成：$stats")
    }

    /**
     * 抹掉"跑过了"的记号，下次开机这条重跑一遍。
     *
     * marker 存在 SharedPreferences 里、不跟库文件走：从 U 盘换进一份外来片库时，本机这份
     * "已经跑过 v$VERSION"的记号还留着，新库里的老问题就会原样留着没人管。
     */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_DONE).apply()
    }

    suspend fun merge(db: AppDatabase): Stats {
        val acc = Accumulator()
        db.withTransaction {
            val now = System.currentTimeMillis()
            val rows = db.videoDao().getActiveForDedup()
            val statOf = db.playLineDao().getActiveLineStats().associateBy { it.videoId }
            val merged = HashSet<Long>()
            for (group in groupDuplicates(rows)) {
                acc.groups++
                val keeper = pickKeeper(group, statOf)
                for (loser in group.filter { it.id != keeper.id }) {
                    merged += loser.id
                    mergeOne(db, keeper, loser, statOf, now, acc)
                }
            }
            for (alias in ALIASES) {
                val pair = resolveAlias(rows, merged, alias, statOf) ?: continue
                acc.groups++
                merged += pair.second.id
                mergeOne(db, pair.first, pair.second, statOf, now, acc)
            }
        }
        return acc.toStats()
    }

    /** 点名表两边缺一边（或落败方已被上一轮并掉）就不动，避免墓碑数虚报 */
    internal fun resolveAlias(
        rows: List<DedupVideoRow>,
        merged: Set<Long>,
        alias: Alias,
        statOf: Map<Long, VideoLineStat>
    ): Pair<DedupVideoRow, DedupVideoRow>? {
        val keepers = rows.filter { it.id !in merged && normEq(it.title, alias.keeperTitle) }
        val loser = rows.singleOrNull { it.id !in merged && normEq(it.title, alias.loserTitle) }
        if (keepers.isEmpty() || loser == null) return null
        return pickKeeper(keepers, statOf) to loser
    }

    private fun normEq(a: String, b: String) = VideoNormalizer.normTitle(a) == VideoNormalizer.normTitle(b)

    private class Accumulator {
        var groups = 0
        var movedLines = 0
        var droppedLines = 0
        var replicatedLines = 0
        var tombstones = 0
        fun toStats() = Stats(groups, movedLines, droppedLines, replicatedLines, tombstones)
    }

    private suspend fun mergeOne(
        db: AppDatabase,
        keeper: DedupVideoRow,
        loser: DedupVideoRow,
        statOf: Map<Long, VideoLineStat>,
        now: Long,
        acc: Accumulator
    ) {
        val keeperEpisodes = statOf[keeper.id]?.maxEpisode ?: 0
        val loserEpisodes = statOf[loser.id]?.maxEpisode ?: 0
        if (keeperEpisodes > 1 && loserEpisodes <= 1) {
            // 电影形态让位给电视剧形态时不搬线：一集都不到的电影线路混进几十集的条目里，看着就像线路坏了
            acc.droppedLines += db.playLineDao().softDeleteAllForVideo(loser.id, now)
        } else {
            acc.movedLines += db.playLineDao().reassignVideo(loser.id, keeper.id, now)
            acc.replicatedLines += db.playLineDao().deleteReplicatedLines(keeper.id)
        }
        db.progressDao().deleteConflicting(loser.id, keeper.id)
        db.progressDao().reassignVideo(loser.id, keeper.id)
        acc.tombstones += db.videoDao().markTombstone(loser.id, now)
        Log.d(TAG, "《${loser.title}》(${loser.year}) 并入《${keeper.title}》(${keeper.year})")
    }

    /** 电视剧形态为先，其次活线路多，再同取更早入库的那条 */
    internal fun pickKeeper(group: List<DedupVideoRow>, statOf: Map<Long, VideoLineStat>): DedupVideoRow =
        group.minWith(
            compareBy<DedupVideoRow> { if ((statOf[it.id]?.maxEpisode ?: 0) > 1) 0 else 1 }
                .thenByDescending { statOf[it.id]?.lineCount ?: 0 }
                .thenBy { it.id }
        )

    /**
     * 并查集分组：判重必有两项相同，而同名或同意简介必居其一（同年+同简介落在简介桶里），
     * 所以只需在"归一剧名桶"和"归一简介桶"内部两两比对，不用全表笛卡尔。
     */
    internal fun groupDuplicates(rows: List<DedupVideoRow>): List<List<DedupVideoRow>> {
        if (rows.size < 2) return emptyList()
        val parent = rows.associate { it.id to it.id }.toMutableMap()
        fun find(id: Long): Long {
            var root = id
            while (parent[root] != root) root = parent[root]!!
            return root
        }
        fun union(a: Long, b: Long) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }

        val byTitle = HashMap<String, MutableList<DedupVideoRow>>()
        val byDesc = HashMap<String, MutableList<DedupVideoRow>>()
        for (r in rows) {
            val t = VideoNormalizer.normTitle(r.title)
            if (t.isNotEmpty()) byTitle.getOrPut(t) { mutableListOf() }.add(r)
            VideoNormalizer.normDesc(r.description)?.let { byDesc.getOrPut(it) { mutableListOf() }.add(r) }
        }
        for (bucket in byTitle.values.toList() + byDesc.values.toList()) {
            for (i in bucket.indices) {
                for (j in i + 1 until bucket.size) {
                    val a = bucket[i]
                    val b = bucket[j]
                    if (VideoNormalizer.isSameVideo(a.title, a.year, a.description, b.title, b.year, b.description)) {
                        union(a.id, b.id)
                    }
                }
            }
        }
        val groups = LinkedHashMap<Long, MutableList<DedupVideoRow>>()
        for (r in rows) groups.getOrPut(find(r.id)) { mutableListOf() }.add(r)
        return groups.values.filter { it.size > 1 }
    }
}
