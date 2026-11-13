package com.redtv.tv.core.data

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.redtv.tv.core.data.LibrarySelfCheck.Verdict
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.util.PerfLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 开机第一次开库之前的片库体检。
 *
 * 为什么要在 Room 之前：预置片库是 Room 用 createFromAsset 自己拷的，拷到一半断电/拔电，
 * 留在磁盘上就是一份"看着像库"的残骸。那份残骸归 Room 管，我们的代码碰不到它——
 * 一旦开库失败，之后每次启动都会在同一个地方再崩一次，永远等不到自愈。
 * 所以这里在开库前先把文件本身读一遍，能把这份库救回来的动作当场做掉。
 *
 * "救回来"不等于"修好"：进度可能在里面的那一份只能复制留证后让路（见 [[copyAside]]），
 * 因为 Room 的默认错误处理一定会删掉它——上一版写着"一个字节都不动"，实测是假的。
 * 判据全在 [[LibrarySelfCheck]]（纯函数，JVM 单测覆盖），这里只做文件动作和挂账。
 */
object LibraryIntegrity {

    private const val TAG = "LibraryIntegrity"
    private val STAMP = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)

    /**
     * 必须在任何一次取库（[AppDatabase.getDatabase]）之前完成。
     * 由 [LibraryReadiness] 把这条时序钉在开库入口：调用方可以在 IO 上异步跑本函数，
     * 开库路径会等门闩，不会让 Room 先跑。
     */
    fun checkAndRecover(context: Context): Verdict {
        val dbFile = context.getDatabasePath(AppDatabase.DB_NAME)
        return runCatching { inspect(context, dbFile) }
            .getOrElse {
                // 体检自己没跑成：不动文件，也不谎报"已确认损坏"，照常开库让原有告警去报
                Log.e(TAG, "片库体检未完成，按原样继续开库", it)
                Verdict.CHECK_FAILED
            }
    }

    private fun inspect(context: Context, dbFile: File): Verdict {
        if (!dbFile.exists() || dbFile.length() <= 0L) {
            // 还没有库：Room 会从预置片库自己铺一份，没什么可修的
            return log(Verdict.NO_FILE, "本机还没有片库文件")
        }

        val headerOk = LibrarySelfCheck.hasSqliteHeader(dbFile)
        val probe = if (headerOk) readFacts(dbFile) else Facts(integrityOk = false, progressReadable = false, progressRows = 0)
        val verdict = LibrarySelfCheck.verdict(
            filePresent = true,
            sqliteHeaderOk = headerOk,
            integrityOk = probe.integrityOk,
            progressReadable = probe.progressReadable,
            progressRows = probe.progressRows
        )
        if (verdict == Verdict.HEALTHY) return log(verdict, "片库完好")
        if (verdict == Verdict.QUARANTINE) return quarantine(dbFile, verdict, probe)
        if (verdict == Verdict.COPY_ASIDE_AND_REPORT) return copyAside(context, dbFile, probe)
        return log(verdict, "这份库读不出所以然，一个字节都没动，照常开库让原有告警去报")
    }

    private data class Facts(val integrityOk: Boolean, val progressReadable: Boolean, val progressRows: Int)

    /**
     * 只读取证用的小心处理器：什么都不做。
     *
     * 三参数的 openDatabase 会挂上框架默认的 DefaultDatabaseErrorHandler——它一收到"库坏了"
     * 就把数据库文件删掉。也就是说：**我们的探针本身就是销毁证据的那一手**。
     * emulator-5554 实测（10-10 14:15:08）同毫秒顺序是
     * `PRAGMA integrity_check → Corruption reported → deleting the database file → 残骸文件已经不见了`，
     * 复制留证还没来得及跑，带进度的残骸就已经没了——④ 要防的事差点由 ④ 自己干出来。
     * 换成空实现后坏库的查询只抛异常，被 runCatching 收成"读不到"，文件保持原样。
     *
     * 同一处理器也供 [LibraryBackup] 的恢复前复检与备份列表打开复用：那些只读探针同样不该删文件。
     */
    internal val NO_DELETION_HANDLER = DatabaseErrorHandler {
        // 删库不是体检该做的事：这里连日志都不打，同一件事由调用方按判定结果统一喊
    }

    /**
     * 只读打开取三项事实。任何一步抛了都按"读不到"处理——读不到不等于没有，
     * 这条方向性判据决定了后面敢不敢动这个文件。
     */
    private fun readFacts(dbFile: File): Facts {
        var integrityOk = false
        var progressReadable = false
        var progressRows = LibrarySelfCheck.ROWS_UNKNOWN
        return runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.path, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                NO_DELETION_HANDLER
            ).use { db ->
                integrityOk = runCatching { db.rawQuery("PRAGMA integrity_check", null).use { c -> c.moveToFirst() && c.getString(0) == "ok" } }.getOrDefault(false)
                runCatching {
                    db.rawQuery(LibraryBackupGate.PROGRESS_COUNT_SQL, null).use { c ->
                        if (c.moveToFirst()) {
                            progressRows = c.getInt(0)
                            progressReadable = true
                        }
                    }
                }
            }
            Facts(integrityOk, progressReadable, progressRows)
        }.getOrElse {
            Log.w(TAG, "只读打开片库失败：${it.message}")
            Facts(integrityOk, progressReadable, progressRows)
        }
    }

    /**
     * 挪走而不是删除：改名保留原样，出问题时还有东西可查。
     * -wal/-shm 必须一起清掉——留着它们，SQLite 会把上一份库的尾帧接到新铺的库上。
     */
    private fun quarantine(dbFile: File, verdict: Verdict, facts: Facts): Verdict {
        // 拼在库文件所在的目录上，别拿相对路径去赌进程的工作目录
        val target = File(dbFile.parentFile, LibrarySelfCheck.quarantineName(dbFile.name, STAMP.format(Date())))
        val startAt = System.currentTimeMillis()
        val moved = runCatching {
            if (target.exists() && !target.delete()) error("同名残骸删不掉")
            dbFile.renameTo(target)
        }.getOrDefault(false)
        if (!moved) {
            // 挪不动就更不能就地重铺新库盖它：原样留着，失败喊出来等人处置
            return log(verdict, "判定该挪走（进度可读=${facts.progressReadable}，行数=${facts.progressRows}），但残骸改名失败，一个字节都没动")
        }
        File("${dbFile.path}-wal").delete()
        File("${dbFile.path}-shm").delete()
        return log(
            verdict,
            "已把损坏的片库挪成 ${target.name}（耗时 ${System.currentTimeMillis() - startAt}ms），" +
                "本次开库会重新铺预置片库"
        )
    }

    /**
     * 进度可能在里面的那一份：复制留证 → 腾开 Room 的路 → 把欠账挂到首页横幅上。
     *
     * 为什么不能像上面那样改名了事：改名要成功，Room 才有地方铺新库；改名一失败，我们连"腾位置"
     * 都做不到，而 Room 接着就会把这份带进度的残骸删掉——用户丢进度还一条记录都查不到。
     * 复制的代价是多占一份 15 MiB，换来的是"副本先落地、原件后消失"这个不可颠倒的顺序。
     */
    private fun copyAside(context: Context, dbFile: File, facts: Facts): Verdict {
        val target = File(dbFile.parentFile, LibrarySelfCheck.quarantineName(dbFile.name, STAMP.format(Date())))
        val startAt = System.currentTimeMillis()
        val reason = LibrarySelfCheck.copyAside(dbFile, target)
        if (reason != null) {
            // 副本没成，原件就更不能动：动了就是拿"以为保住了"换真字节。此时 Room 仍会接手删库，
            // 这件事必须喊出来，而且要挂在横幅上——光有这一行日志，下次开机谁也不会翻 logcat
            LibraryRecovery.record(
                context,
                LibrarySelfCheck.recoveryNotice(null, facts.progressRows) + "（复制残骸失败：$reason）"
            )
            return log(Verdict.COPY_ASIDE_AND_REPORT, "残骸没复制成（$reason），原件仍在原位，Room 开库后可能就地删掉它")
        }
        val removed = runCatching { dbFile.delete() }.getOrDefault(false)
        File("${dbFile.path}-wal").delete()
        File("${dbFile.path}-shm").delete()
        LibraryRecovery.record(
            context,
            LibrarySelfCheck.recoveryNotice(
                if (removed) target.name else "${target.name}（原件没删掉，Room 仍会接手处理）",
                facts.progressRows
            )
        )
        return log(
            Verdict.COPY_ASIDE_AND_REPORT,
            "已把带进度的残骸复制成 ${target.name}（耗时 ${System.currentTimeMillis() - startAt}ms，" +
                "进度行数=${facts.progressRows}，原件${if (removed) "已腾开" else "没腾开"}），" +
                "本次开库会重新铺预置片库，首页挂横幅等用户处置"
        )
    }

    private fun log(verdict: Verdict, detail: String): Verdict {
        // 损坏等级的一律走 Error：现场只有 logcat，这一行要在一堆采集噪声里抬得起头
        if (verdict == Verdict.HEALTHY || verdict == Verdict.NO_FILE) PerfLog.i(TAG, "片库体检[$verdict]: $detail")
        else Log.e(TAG, "片库体检[$verdict]: $detail")
        return verdict
    }
}
