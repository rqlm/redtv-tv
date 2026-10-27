package com.redtv.tv.trainer

import java.io.File
import java.sql.Connection

sealed class TombstoneChoice {
    data class Single(val id: Long) : TombstoneChoice()
    object None : TombstoneChoice()
    data class Ambiguous(val rows: List<VideoRow>) : TombstoneChoice()
}

sealed class TombstoneOutcome {
    data class Purged(val id: Long, val linesDropped: Int) : TombstoneOutcome()
    object NotLive : TombstoneOutcome()
    data class Refused(val reason: String) : TombstoneOutcome()
}

data class TombstoneApplied(val videosTombstoned: Int, val linesDropped: Int)

/**
 * 直接对 asset 库打墓碑（spec §7.1/§9.2）。口径与 app 侧 `RedLinePurgeMigration` 逐条对齐：
 * 先软删全部线路，再 `deleted=1 且 status=0`（只写 deleted 会被当成下架），
 * 最后清所有墓碑行的观看痕迹。
 *
 * 落盘只在**计数校验通过之后**发生：`after == before - 1` 不成立就抛，原库一个字节不动。
 */
object AssetTombstone {

    fun choose(liveRows: List<VideoRow>, title: String, year: String?): TombstoneChoice {
        val exact = liveRows.filter { it.title == title && (it.year ?: "") == (year ?: "") }
        if (exact.size == 1) return TombstoneChoice.Single(exact.first().numericId)
        if (exact.size > 1) return TombstoneChoice.Ambiguous(exact)
        val key = mergeKey(title, year)
        val cands = liveRows.filter { it.key == key }
        return when {
            cands.isEmpty() -> TombstoneChoice.None
            cands.size == 1 -> TombstoneChoice.Single(cands.first().numericId)
            else -> TombstoneChoice.Ambiguous(cands)
        }
    }

    /** ids 是 Long（数字主键），拼进 SQL 没有注入面；换成题名就必须用参数化了 */
    fun tombstone(conn: Connection, ids: List<Long>, now: Long): TombstoneApplied {
        require(ids.isNotEmpty()) { "空 id 清单不打墓碑" }
        val oldAuto = conn.autoCommit
        conn.autoCommit = false
        try {
            var lines = 0
            var videos = 0
            conn.createStatement().use { st ->
                for (id in ids) {
                    lines += st.executeUpdate(
                        "UPDATE tb_play_line SET deleted = 1, update_time = $now WHERE video_id = $id AND deleted = 0"
                    )
                    videos += st.executeUpdate(
                        "UPDATE tb_video SET deleted = 1, status = 0, update_time = $now WHERE id = $id"
                    )
                }
                st.executeUpdate(
                    "DELETE FROM tb_watch_progress WHERE video_id IN" +
                        " (SELECT id FROM tb_video WHERE deleted = 1 OR status = 0)"
                )
            }
            conn.commit()
            return TombstoneApplied(videos, lines)
        } catch (e: Exception) {
            conn.rollback()
            throw e
        } finally {
            conn.autoCommit = oldAuto
        }
    }

    fun purge(
        assetDb: File,
        backupRoot: File,
        entry: TitleYearPair,
        now: Long
    ): TombstoneOutcome {
        require(assetDb.isFile) { "找不到 asset 库：$assetDb" }
        backupRoot.mkdirs()
        val stamp = System.currentTimeMillis()
        val backup = File(backupRoot, "asset-backup-$stamp.db")
        assetDb.copyTo(backup, overwrite = true)

        val work = File(assetDb.parentFile, DB_NAME + ".review-work")
        assetDb.copyTo(work, overwrite = true)
        try {
            val before = LibrarySource.verifyAndCount(work)
            val rows = LibrarySource.readRows(work)
            when (val choice = choose(rows.filter { it.live }, entry.title, entry.year)) {
                TombstoneChoice.None -> return TombstoneOutcome.NotLive
                is TombstoneChoice.Ambiguous -> return TombstoneOutcome.Refused(
                    "题名「${entry.title}」在 asset 库里命中 ${choice.rows.size} 行（id=" +
                        choice.rows.joinToString(",") { it.id } + "），歧义不清退"
                )
                is TombstoneChoice.Single -> {
                    val applied = LibrarySource.connect(work).use { tombstone(it, listOf(choice.id), now) }
                    require(applied.videosTombstoned == 1) {
                        "墓碑只该改 1 行，实际 ${applied.videosTombstoned} 行：回滚不写盘"
                    }
                    val after = LibrarySource.verifyAndCount(work)
                    require(after == before - 1) {
                        "活条目从 $before 变成 $after，不是减 1：回滚不写盘"
                    }
                    for (side in listOf("-wal", "-shm")) {
                        val f = File(work.parentFile, work.name + side)
                        if (f.exists()) f.delete()
                    }
                    ReviewIo.atomicReplaceFrom(assetDb, work)
                    require(
                        listOf("-wal", "-shm").none { File(assetDb.parentFile, assetDb.name + it).exists() }
                    ) { "asset 目录里留下了 sidecar：那会被打进 APK" }
                    return TombstoneOutcome.Purged(choice.id, applied.linesDropped)
                }
            }
        } finally {
            // 成功路径上 work 已被改名顶替 asset 库，这里只会删不掉；失败路径必须把它连同自己的 sidecar 一起清走，
            // 绝不让 redtv.db.review-work* 残留在 assets 目录里被打包。
            work.delete()
            listOf("-wal", "-shm").forEach { File(work.parentFile, work.name + it).delete() }
        }
    }

    private const val DB_NAME = "redtv.db"
}
