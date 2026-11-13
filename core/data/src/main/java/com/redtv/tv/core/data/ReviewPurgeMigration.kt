package com.redtv.tv.core.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.common.VideoNormalizer
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 复查闭环的设备侧生效通道（spec §10.3）。
 *
 * 台账（labels.tsv）与 asset 墓碑都只在电脑上，只有这张随包的派生表能告诉盒子
 * 「用户判过哪些片子不留」。它不认 id：老设备的 id 与预置库本来就不一致，
 * 只按「标题 + 年份」定位，与 CategoryFixMigration / RedLinePurgeMigration 同一口径。
 *
 * 幂等靠**内容哈希**而不是版本号。这张表每轮 review 整体重写，写死版本号的那些轮
 * 一旦忘了 bump 就会在设备上静默欠账；内容哈希天然是"变了就重放、没变就不动"。
 * 重放安全的前提是命中判据只取活行（`deleted = 0 AND status = 1`），
 * 已经是墓碑或拦停态的行第二次查不出来——这条由 ReviewPurgeMigrationTest 钉在 Daos.kt 上。
 */
object ReviewPurgeMigration {

    private const val TAG = "ReviewPurge"
    private const val PREFS = "review_purge"
    private const val KEY_APPLIED = "applied_sha256"

    /**
     * 随包表名。app 侧编不进 trainer，`ReviewPurgeTable.PATH` 的目录段搬不过来，
     * 这里只能写文件名——两侧必须指向同一个文件，由 ReviewPurgeMigrationTest 的源码守卫钉住。
     */
    const val ASSET_NAME = "review_purges.tsv"

    /** 表里的一行。年份空串在读取时就归一成 null：SQL 侧的 `year IS :year` 是 NULL 安全比较 */
    internal data class PurgeRow(val title: String, val year: String?)

    /** 一条指令在库里的落点；ids 为空＝未命中，未命中不静默（要进日志） */
    internal data class Target(val row: PurgeRow, val ids: List<Long>) {
        val hit: Boolean get() = ids.isNotEmpty()
    }

    internal data class Stats(
        val tableRows: Int,
        val hitRows: Int,
        val videosTombstoned: Int,
        val linesDropped: Int,
        val progressPruned: Int
    ) {
        val missedRows: Int get() = tableRows - hitRows
    }

    suspend fun runIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bytes = runCatching {
            withContext(Dispatchers.IO) { context.assets.open(ASSET_NAME).use { it.readBytes() } }
        }.getOrElse {
            // 首轮 review 之前盘上还没有这张表：没有内容可应用，但**不写哈希**——
            // 写了就等于"这台设备永远不需要复查清退"，将来装上带表的新包也读不到账
            Log.i(TAG, "随包还没有 $ASSET_NAME（${it.message}）：本轮无可应用清退")
            return
        }
        val current = sha256(bytes)
        if (prefs.getString(KEY_APPLIED, null) == current) return
        val rows = try {
            parse(String(bytes, Charsets.UTF_8))
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "$ASSET_NAME 解析失败，整表不应用（下次开机重试）: ${e.message}", e)
            return
        }
        val stats = runCatching {
            withContext(Dispatchers.IO) { apply(AppDatabase.getDatabase(context), rows) }
        }.onFailure { Log.e(TAG, "复查清退迁移失败，下次开机重试: ${it.message}", it) }.getOrNull() ?: return
        prefs.edit().putString(KEY_APPLIED, current).apply()
        Log.i(
            TAG,
            "复查清退迁移完成：表内 ${stats.tableRows} 条，命中 ${stats.hitRows} 条、未命中 ${stats.missedRows} 条；" +
                "写墓碑 ${stats.videosTombstoned} 行、软删线路 ${stats.linesDropped} 条、" +
                "清观看痕迹 ${stats.progressPruned} 条（哈希 ${current.take(8)}）"
        )
    }

    /**
     * 抹掉记号，让下一次开机在这份库上重跑一遍（从 U 盘恢复片库时用）。
     *
     * 恢复回来的可能是老包时代导出的片库，里面那些已经判过不留的片子还活着；
     * 不抹记号就等于承认"这台设备上的库不再受裁决约束"。
     */
    fun resetMarker(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_APPLIED).apply()
    }

    /** 严格解析：坏行带行号当场抛。宁可整张表不应用，也不能把"半张表"当成一整张 */
    internal fun parse(text: String): List<PurgeRow> {
        val out = ArrayList<PurgeRow>()
        val seen = HashSet<String>()
        for ((i, raw) in text.split("\n").withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank() || line.startsWith("#")) continue
            val c = line.split('\t')
            require(c.size == 2) {
                "$ASSET_NAME 第 ${i + 1} 行应该是「题名⇥年份」两列，实测 ${c.size} 列：[${line}]"
            }
            val title = c[0].trim()
            require(VideoNormalizer.normTitle(title).isNotEmpty()) {
                "$ASSET_NAME 第 ${i + 1} 行题名归一后为空，这一行清退不了任何片子：[${c[0]}]"
            }
            val year = c[1].trim().ifBlank { null }
            // 折叠重复键只为本轮少打一次无用 SQL，不参与"命中/未命中"口径（那条按表内行数算）
            if (seen.add(VideoNormalizer.dedupKey(title, year ?: ""))) out.add(PurgeRow(title, year))
        }
        return out
    }

    internal fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            String.format(Locale.US, "%02x", it)
        }

    /**
     * 逐条按「标题+年份」取活行。表里每一条都要出结果（哪怕空），因为日志里的
     * 「未命中 K 条」就是从这里数出来的——表内有、库里查不到，只能是设备上的行被改过标题/年份
     * 或本来只在电脑上存在过，两种都必须让人看见（spec §10.3）。
     */
    internal fun selectTargets(rows: List<PurgeRow>, liveIdsOf: (PurgeRow) -> List<Long>): List<Target> =
        rows.map { Target(it, liveIdsOf(it)) }

    /**
     * 单事务整表：中途抛异常就全回滚，哈希也不写，下次开机重来。
     * 痕迹清理放在最后，一句 `deleteProgressOfPurged()` 按墓碑口径扫，本轮新退的和历史上遗留的一并收。
     */
    internal suspend fun apply(db: AppDatabase, rows: List<PurgeRow>): Stats {
        var hitRows = 0
        var videos = 0
        var lines = 0
        var pruned = 0
        db.withTransaction {
            val now = System.currentTimeMillis()
            // DAO 是 suspend，装不进 `(PurgeRow) -> List<Long>`；先在事务里取齐，再交给纯函数拼结果
            val liveIds = rows.associateWith { row ->
                db.videoDao().getActiveIdsByTitleYear(row.title, row.year)
            }
            for (target in selectTargets(rows) { liveIds.getValue(it) }) {
                if (!target.hit) continue
                hitRows++
                for (id in target.ids) {
                    lines += db.playLineDao().softDeleteAllForVideo(id, now)
                    videos += db.videoDao().markTombstone(id, now)
                }
            }
            pruned = db.progressDao().deleteProgressOfPurged()
        }
        return Stats(rows.size, hitRows, videos, lines, pruned)
    }
}
