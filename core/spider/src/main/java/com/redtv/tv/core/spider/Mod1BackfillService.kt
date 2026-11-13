package com.redtv.tv.core.spider

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.redtv.tv.core.common.FilterRouter
import com.redtv.tv.core.common.SpiderWriteGate
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * 存量补判（spec §6.3）：把迁移后仍是 `DEFAULT 1` 的活条目逐批判一次，写回三态。
 *
 * 三件承重设计：
 * - **id 游标**：不用 `mod1_state` 当"已判"标记——默认值 1 与"判为符合"同形，分不开；
 * - **中断可续**：每批写完立刻落游标，工单被杀只会重跑本批，不会从头来；
 * - **写闸**：一次只写一批并持 [SpiderWriteGate]，与采集/回填不并发写 tb_video。
 */
class Mod1BackfillService(private val context: Context) {

    data class Batch(
        val done: Boolean,
        val deferred: Boolean,
        val judged: Int,
        val fit: Int,
        val doubt: Int,
        val reject: Int,
        val total: Int
    )

    suspend fun run(): Batch = withContext(Dispatchers.IO) {
        val db = AppDatabase.getDatabase(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var cursor = prefs.getLong(KEY_CURSOR, 0L)
        var judged = 0
        var fit = 0
        var doubt = 0
        var reject = 0
        val total = db.videoDao().countActive()
        val mod1 = FilterModelSource.mod1(context)
        val legacy = FilterModelSource.model(context)

        while (true) {
            coroutineContext.ensureActive()
            val rows = db.videoDao().getMod1BackfillRows(cursor, BATCH)
            if (rows.isEmpty()) {
                prefs.edit().putLong(KEY_CURSOR, cursor).putBoolean(KEY_DONE, true).apply()
                Log.i(TAG, "筛查完成 $judged/$total（符合 $fit · 待确认 $doubt · 不符合 $reject）")
                return@withContext Batch(true, false, judged, fit, doubt, reject, total)
            }
            val verdicts = rows.map { r ->
                r.id to FilterRouter.judge(r.title, r.description.orEmpty(), mod1, legacy)
            }
            if (!SpiderWriteGate.tryEnter()) {
                Log.i(TAG, "写闸忙，补判让路（已判 $judged/$total）")
                return@withContext Batch(false, true, judged, fit, doubt, reject, total)
            }
            val now = System.currentTimeMillis()
            try {
                db.withTransaction {
                    for ((id, v) in verdicts) db.videoDao().applyMod1(id, v.state, v.status, now)
                }
            } finally {
                SpiderWriteGate.leave()
            }
            cursor = nextCursor(cursor, rows.map { it.id })
            prefs.edit().putLong(KEY_CURSOR, cursor).apply()
            judged += rows.size
            fit += verdicts.count { it.second.state == FilterRouter.STATE_FIT }
            doubt += verdicts.count { it.second.state == FilterRouter.STATE_DOUBT }
            reject += verdicts.count { it.second.state == FilterRouter.STATE_REJECT }
            if (isDone(rows.size, BATCH)) {
                prefs.edit().putBoolean(KEY_DONE, true).apply()
                Log.i(TAG, "筛查完成 $judged/$total（符合 $fit · 待确认 $doubt · 不符合 $reject）")
                return@withContext Batch(true, false, judged, fit, doubt, reject, total)
            }
        }
        error("不可达")
    }

    companion object {
        private const val TAG = "Mod1Backfill"

        /** 文件名与完成标记要跨类读，所以是 internal：两处各抄一份字面量，抄错就变成"永远重排" */
        internal const val PREFS = "mod1"
        internal const val KEY_DONE = "backfill_done"
        private const val KEY_CURSOR = "backfill_cursor"

        /** 一批 20 条：872 条约 44 批，整轮 30–90 秒（spec §6.3） */
        internal const val BATCH = 20

        /** 游标只前进到本批最后一条；空批原样返回（不许把游标推给"没看见过的行"） */
        internal fun nextCursor(current: Long, ids: List<Long>): Long =
            if (ids.isEmpty()) current else ids.max()

        internal fun isDone(rows: Int, batch: Int): Boolean = rows < batch
    }
}
