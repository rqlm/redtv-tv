package com.redtv.tv.core.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.sqlite.db.SupportSQLiteDatabase
import com.redtv.tv.DeviceId
import com.redtv.tv.core.data.LibraryBackupGate.RestoreVerdict
import com.redtv.tv.core.data.local.AppDatabase
import com.redtv.tv.core.common.SpiderWriteGate
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * 片库备份/恢复（用户裁定的路线 D）：志愿者在设置页里把片库连同观看进度拷到 U 盘，
 * 再在新盒子上从 U 盘恢复——不需要笔记本、不需要 adb、也不需要临时 debuggable 包。
 *
 * 恢复分两段：先把候选库复制进自己的 filesDir 校验并改写设备号（暂存），
 * 真正覆盖发生在下一次启动、Room 还没开库之前（见 [applyPendingRestore]）。
 * 不在运行时直接覆盖正在打开的库——采集 worker 随时可能持有连接，那等于当场把片库搅坏。
 */
class LibraryBackup(private val context: Context) {

    /**
     * 备份落点。
     *
     * portable=false 表示这个位置在应用目录里：卸载（部分机型还包括"清除数据"）会跟着一起删掉，
     * 只能当同机应急，不能当迁移介质。分区存储（Android 10+）之后 U 盘上只剩这一处写得进去，
     * 所以它排在卷根后面但不省略。
     */
    data class Volume(val dir: File, val label: String, val portable: Boolean)

    data class Entry(
        val file: File,
        val stamp: String,
        val volume: Volume,
        val liveCount: Int,
        val progressCount: Int,
        val verdict: RestoreVerdict
    )

    data class Scan(
        val exportVolume: Volume?,
        val entries: List<Entry>,
        val exportFailure: Failure? = null
    )

    sealed interface Export {
        data class Saved(
            val volume: Volume,
            val stamp: String,
            val liveCount: Int,
            val progressCount: Int
        ) : Export

        data class Failed(val reason: Failure) : Export
        object NeedsPermission : Export
    }

    sealed interface Failure {
        object NO_TARGET : Failure
        object LIBRARY_NOT_READY : Failure

        /** U 盘放不下这次导出：把所需与可用原样带给设置页，别让用户只看到一句"失败了" */
        data class NO_SPACE(val requiredBytes: Long, val availableBytes: Long) : Failure
        object IO_ERROR : Failure
    }

    sealed interface Restore {
        data class Staged(val liveCount: Int, val progressCount: Int, val retagged: Int) : Restore
        data class Blocked(val verdict: RestoreVerdict) : Restore
        object NotScheduled : Restore
        object Cancelled : Restore
    }

    // ---- 导出 ----

    suspend fun export(target: Volume): Export = withContext(Dispatchers.IO) {
        // 导出和采集/回填读的是同一份库：拿不到写闸就按"片库还没准备好"回绝，绝不并发拷一份正在被写的库。
        // 闸必须在最外层拿、在 finally 里放：这条路径上提前 return 与异常都有好几条，漏一条就永久占死写闸
        if (!SpiderWriteGate.tryEnter()) {
            return@withContext Export.Failed(Failure.LIBRARY_NOT_READY)
        }
        try {
            if (needsRuntimePermission() && !hasStoragePermission()) {
                return@withContext Export.NeedsPermission
            }
            val dbFile = context.getDatabasePath(AppDatabase.DB_NAME)
            if (!dbFile.exists() || dbFile.length() <= 0L) {
                return@withContext Export.Failed(Failure.LIBRARY_NOT_READY)
            }
            val destination = destination(candidateVolumes(), target)
            destination.failure?.let { return@withContext Export.Failed(it) }
            dropStaleParts(target.dir)
            val second = STAMP.format(Date())
            val outcome = runCatching {
                val db = AppDatabase.getDatabase(context).openHelper.writableDatabase
                // 反复试到水位线全部并回主文件为止：库被读事务占着时 checkpoint 返回 busy=1 而不是抛错，
                // 先前的版本不读结果行，拷出来的备份就静默缺最近的写入（U 盘交到下一台机器时没人看得出）。
                // 试不成宁可整单失败——一份缺帧的"备份"比没有备份更危险
                val merged = LibraryBackupGate.settle(
                    attempts = CHECKPOINT_ATTEMPTS,
                    delayMs = CHECKPOINT_RETRY_DELAY_MS,
                    probe = { db.checkpointVerified() }
                )
                if (!merged) throw IOException("WAL 未并回主文件，放弃本次导出")
                val live = db.scalar(LibraryBackupGate.LIVE_COUNT_SQL)
                val progress = db.scalar(LibraryBackupGate.PROGRESS_COUNT_SQL)
                val stamp = LibraryBackupPublisher.publish(dbFile, target.dir, second, ::verifyExported)
                Export.Saved(target, stamp, live, progress)
            }
            outcome.fold(
                onSuccess = { it },
                onFailure = {
                    Log.e(TAG, "导出片库失败", it)
                    Export.Failed(Failure.IO_ERROR)
                }
            )
        } finally {
            SpiderWriteGate.leave()
        }
    }

    /**
     * 导出件当场自验：`.part` → 正式名只防"拷到一半"，防不了源库在拷贝过程中被并发 checkpoint/写坏。
     * 发布前对 **目标卷上的临时件**重跑恢复侧同样的内容级探针：SQLite 头 → `PRAGMA integrity_check`
     * → `identity_hash` 与本机库一致。坏库在 Android `SQLiteDatabase` 上是开库/查表当场抛异常，
     * 所以整段必须 `runCatching`：异常与 false 同等判不合格（[RestoreVerdict.CORRUPT]），
     * 由调用方改名 `.rejected` 留痕。
     */
    private fun verifyExported(file: File): RestoreVerdict = runCatching {
        if (!hasSqliteHeader(file)) {
            return@runCatching LibraryBackupGate.restoreVerdict(
                filePresent = file.exists(),
                canRead = file.canRead(),
                sqliteHeaderOk = false,
                integrityOk = false,
                schemaHashOk = false
            )
        }
        val expected = onDiskIdentityHash()
        val verdict = openReadonly(file).use { db ->
            val integrity = db.scalarText("PRAGMA integrity_check")
            val hash = db.scalarText(LibraryBackupGate.IDENTITY_HASH_SQL)
            LibraryBackupGate.restoreVerdict(
                filePresent = file.exists(),
                canRead = file.canRead(),
                sqliteHeaderOk = true,
                integrityOk = integrity == "ok",
                schemaHashOk = expected != null && hash == expected
            )
        }
        dropOwnSidecars(file)
        verdict
    }.getOrElse {
        Log.e(TAG, "导出件自验抛异常，按损坏处理", it)
        dropOwnSidecars(file)
        RestoreVerdict.CORRUPT
    }

    /**
     * 只读打开 WAL 库会在旁边留下 `-wal`/`-shm`。这两份是**我们自己开库开出来的**暂挂文件，不是备份内容
     * （导出前已 checkpoint 并只拷主文件），与恢复侧同一口径当场收走——U 盘是要交到下一台机器手上的。
     *
     * 只对刚由本次导出生成的临时件调用：盘上来历不明的同名旁挂文件（有人整目录手抄过活的设备库）一律不碰，
     * 那里面可能带着那次拷贝之后真正的新写入，删了等于替用户丢数据。列表侧 [inspect] 因此刻意不清理，
     * 见 `docs/route-d-library-backup.md` §4 的第 11 条。
     */
    private fun dropOwnSidecars(file: File) {
        File("${file.path}-wal").delete()
        File("${file.path}-shm").delete()
    }

    /**
     * 收走本目录里"上一次导出没走完"的 `.part`。
     *
     * 只认与 [LibraryBackupGate.fileName] 同形的名字（`redtv-<定宽时刻>.db.part`）：那是我们自己
     * 写到一半的产物，既不可能被恢复列表选中，也不会被用户当成备份。盘上来历不明的 `.part`
     * 一律不碰——与 [dropOwnSidecars] 同一条口径：不是本次导出的东西，删了可能替用户丢数据。
     * 失败只记 W 级：清理是卫生动作，删不掉不该让整次导出失败。
     */
    private fun dropStaleParts(dir: File) {
        runCatching {
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(PART_SUFFIX) &&
                    LibraryBackupGate.stampOf(f.name.removeSuffix(PART_SUFFIX)) != null &&
                    !f.delete()
                ) {
                    Log.w(TAG, "陈旧 .part 删不掉：${f.name}")
                }
            }
        }.onFailure { Log.w(TAG, "清理陈旧 .part 失败：${dir.path}", it) }
    }

    // ---- 列表 ----

    suspend fun scan(): Scan = withContext(Dispatchers.IO) {
        val volumes = candidateVolumes()
        // 本机指纹只读一次：每条备份都开一次本地库既慢，答案也不会不同
        val expectedHash = onDiskIdentityHash()
        val entries = volumes
            .flatMap { volume -> listBackups(volume.dir).map { it to volume } }
            .distinctBy { (file, _) -> file.absolutePath }
            // 文件名带定宽时刻，字典序就是时间序，倒着排最新在上
            .sortedByDescending { (file, _) -> file.name }
            .take(LibraryBackupGate.MAX_LISTED)
            .map { (file, volume) -> inspect(file, volume, expectedHash) }
        val destination = destination(volumes)
        Scan(destination.volume, entries, destination.failure)
    }

    private fun listBackups(dir: File): List<File> =
        runCatching {
            // 发布期间短暂存在的零字节占位文件（包括此时断电留下的）不能当作可恢复库。
            dir.listFiles()?.filter {
                LibraryBackupGate.stampOf(it.name) != null && it.isFile && it.length() > 0
            }.orEmpty()
        }
            .onFailure { Log.w(TAG, "读备份目录失败：${dir.path}", it) }
            .getOrDefault(emptyList())

    /**
     * 列每一条都要开一次库数活部数，所以只读打开、只跑两条 COUNT，不做 integrity_check（那是恢复时才做的）。
     * `identity_hash` 例外：它决定这份库能不能覆盖本机，必须在列表阶段就判出来；
     * 对不上时仍把条数摆给人看（"里面有 872 部，只是版本对不上"），只是恢复按钮不可点。
     *
     * 刻意**不**在这里清 `-wal`/`-shm`（与 [dropOwnSidecars] 的口径不同）：列表面对的是盘上任意一份同名文件，
     * 旁挂文件可能是别人整目录手抄来的、里面带着真尾帧，删它等于替用户丢数据；代价只是每次翻列表都可能
     * 在盘上多留两份暂挂文件，登记为缺口（`docs/route-d-library-backup.md` §4 第 11 条）。
     */
    private fun inspect(file: File, volume: Volume, expectedHash: String?): Entry {
        val stamp = LibraryBackupGate.stampOf(file.name)
            ?: return Entry(file, "", volume, 0, 0, RestoreVerdict.NO_FILE)
        if (!file.exists()) return Entry(file, stamp, volume, 0, 0, RestoreVerdict.NO_FILE)
        if (!file.canRead()) return Entry(file, stamp, volume, 0, 0, RestoreVerdict.NOT_READABLE)
        if (!hasSqliteHeader(file)) return Entry(file, stamp, volume, 0, 0, RestoreVerdict.NOT_SQLITE)
        return runCatching {
            openReadonly(file).use { db ->
                val hash = db.scalarText(LibraryBackupGate.IDENTITY_HASH_SQL)
                Entry(
                    file, stamp, volume,
                    db.scalar(LibraryBackupGate.LIVE_COUNT_SQL),
                    db.scalar(LibraryBackupGate.PROGRESS_COUNT_SQL),
                    LibraryBackupGate.listingVerdict(
                        filePresent = true,
                        canRead = true,
                        sqliteHeaderOk = true,
                        openOk = true,
                        // 本机库还没建/打不开时读不到基准，同样不敢放行
                        schemaHashOk = expectedHash != null && hash == expectedHash
                    )
                )
            }
        }.getOrElse {
            Log.w(TAG, "备份打不开：${file.path}", it)
            Entry(
                file, stamp, volume, 0, 0,
                LibraryBackupGate.listingVerdict(
                    filePresent = true, canRead = true, sqliteHeaderOk = true,
                    openOk = false, schemaHashOk = false
                )
            )
        }
    }

    // ---- 恢复：暂存 ----

    /** 取消与登记只能有一个先成功。登记开始后由带日期的 cancelPendingRestore 接管。 */
    class RestoreRequest(private val onWriting: () -> Unit = {}) {
        private val pending = java.util.concurrent.atomic.AtomicBoolean(true)

        fun cancel(): Boolean = pending.compareAndSet(true, false)

        fun beginCommit(): Boolean {
            if (!pending.compareAndSet(true, false)) return false
            onWriting()
            return true
        }

        internal val cancelledBeforeCommit: Boolean get() = !pending.get()
    }

    /**
     * 校验 + 改写设备号 + 记下待恢复，但**不碰本机正在用的库**。
     * 改写这一步是路线 A 踩出来的：换签名密钥（或换一台机器）后 ANDROID_ID 会变，
     * 旧设备号下的进度行会被"继续观看"的过滤条件整栏隔离掉。
     */
    suspend fun stageRestore(entry: Entry, request: RestoreRequest = RestoreRequest()): Restore =
        withContext(Dispatchers.IO) {
            synchronized(restoreLock) { stageLocked(entry, request) }
        }

    private fun stageLocked(entry: Entry, request: RestoreRequest): Restore {
        if (request.cancelledBeforeCommit) return Restore.Cancelled
        // 先同步撤销旧的待办，不能让旧标记在下一次开机指向这次尚未校验的副本。
        if (!clearPending(null)) return Restore.NotScheduled
        val staged = File(context.filesDir, STAGING_NAME)
        if (!RestoreSourceCopy.copy(entry.file, staged)) {
            Log.e(TAG, "备份拷不进暂存：${entry.file.path}")
            return Restore.Blocked(RestoreVerdict.NOT_READABLE)
        }
        return when (val gate = validateAndRetag(staged, DeviceId.get(context))) {
            is Gate.Refuse -> {
                RestoreSourceCopy.discard(staged)
                Restore.Blocked(gate.verdict)
            }
            is Gate.Pass -> {
                if (!request.beginCommit()) {
                    RestoreSourceCopy.discard(staged)
                    return Restore.Cancelled
                }
                // 必须等日期、路径一同落盘才能允许立即重启。
                val saved = prefs().edit().putString(KEY_PENDING, staged.absolutePath)
                    .putString(KEY_PENDING_STAMP, entry.stamp).remove(KEY_RESULT).commit()
                if (!saved) {
                    RestoreSourceCopy.discard(staged)
                    clearPending(null)
                    return Restore.NotScheduled
                }
                status.value = RestoreStatus(stamp = entry.stamp)
                Restore.Staged(entry.liveCount, entry.progressCount, gate.retagged)
            }
        }
    }

    private sealed interface Gate {
        data class Pass(val retagged: Int) : Gate
        data class Refuse(val verdict: RestoreVerdict) : Gate
    }

    private fun validateAndRetag(file: File, localDeviceId: String): Gate {
        val expected = currentIdentityHash()
        val gate = runCatching {
            openReadwrite(file).use { db ->
                val integrity = db.scalarText("PRAGMA integrity_check")
                val hash = db.scalarText(LibraryBackupGate.IDENTITY_HASH_SQL)
                val verdict = LibraryBackupGate.restoreVerdict(
                    filePresent = file.exists(),
                    canRead = file.canRead(),
                    sqliteHeaderOk = true,
                    integrityOk = integrity == "ok",
                    // 指纹对不上时 Room 会崩在"覆盖之后"的开库那一刻，所以必须在覆盖之前拒掉
                    schemaHashOk = expected != null && hash == expected
                )
                if (verdict != RestoreVerdict.OK) return@use Gate.Refuse(verdict)
                val retagged = db.scalar(LibraryBackupGate.RETAG_COUNT_SQL, localDeviceId)
                db.updateRetag(localDeviceId)
                // 设备号改写先落在 WAL 里；并不回主文件就等于没改——换库只搬主文件，
                // 旧 device_id 会把"继续观看/已看完"整栏隔离，所以这一道必须拒绝而不是记一笔继续
                val settled = LibraryBackupGate.settle(
                    attempts = CHECKPOINT_ATTEMPTS,
                    delayMs = CHECKPOINT_RETRY_DELAY_MS,
                    probe = { db.checkpointVerified() }
                )
                if (!settled) {
                    Log.e(TAG, "暂存库水位线没并回主文件，拒绝恢复（设备号改写会随 WAL 丢失）")
                    return@use Gate.Refuse(RestoreVerdict.CORRUPT)
                }
                Gate.Pass(retagged)
            }
        }.getOrElse {
            Log.e(TAG, "校验备份失败", it)
            Gate.Refuse(RestoreVerdict.CORRUPT)
        }
        if (gate is Gate.Pass) {
            // checkpoint 已把全部帧并入主文件；空的 sidecar 不必跟着暂存件等到下次开机
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
        return gate
    }

    /**
     * 本机 Room 的 schema 指纹。设备库能正常打开就说明它和当前编译出的 schema 一致
     * （不一致时 Room 自己在开库时就会抛），所以拿它当"该恢复成什么样"的基准，不再抄第二份常量。
     */
    private fun currentIdentityHash(): String? = runCatching {
        AppDatabase.getDatabase(context).openHelper.readableDatabase
            .scalarText(LibraryBackupGate.IDENTITY_HASH_SQL)
    }.getOrNull()

    /**
     * 与 [currentIdentityHash] 同一个事实（本机库 `room_master_table` 里的指纹），但**不开 Room**。
     * [applyPendingRestore] 跑在 Room 第一次开库之前：走 AppDatabase 会把库提前打开（还可能当场跑迁移），
     * 换库之后那个连接仍绑在被改名的旧文件上——等于在活的连接下抽掉底。
     */
    private fun onDiskIdentityHash(): String? = runCatching {
        val target = context.getDatabasePath(AppDatabase.DB_NAME)
        if (!target.exists()) return@runCatching null
        openReadwrite(target).use { it.scalarText(LibraryBackupGate.IDENTITY_HASH_SQL) }
    }.onFailure { Log.w(TAG, "本机库指纹读取抛异常，调用方按'读不到'处理：${context.getDatabasePath(AppDatabase.DB_NAME).path}", it) }
        .getOrNull()

    /** 旧版只有暂存路径，用空串表示日期未知。null 表示没有排队的恢复。 */
    data class RestoreStatus(val stamp: String? = null, val notice: String? = null)

    private val restoreLock = Any()
    private val status by lazy {
        val stamp = if (hasPendingRestore()) prefs().getString(KEY_PENDING_STAMP, null).orEmpty() else null
        MutableStateFlow(RestoreStatus(stamp, prefs().getString(KEY_RESULT, null)))
    }
    val restoreStatus: StateFlow<RestoreStatus> get() = status

    fun hasPendingRestore(): Boolean = prefs().getString(KEY_PENDING, null) != null

    /** commit 失败时偏好内存值也可能已经改变，不能再让盘上的旧请求找到可换入的文件。 */
    private fun clearPending(notice: String?): Boolean {
        val previous = status.value
        val saved = prefs().edit().remove(KEY_PENDING).remove(KEY_PENDING_STAMP)
            .putString(KEY_RESULT, notice).commit()
        if (saved) {
            status.value = RestoreStatus(notice = notice)
            return true
        }
        val staged = File(context.filesDir, STAGING_NAME)
        RestoreSourceCopy.discard(staged)
        status.value = if (staged.exists()) {
            previous.copy(notice = "无法撤销恢复，重启仍可能覆盖片库。请检查本机空间再取消。")
        } else {
            RestoreStatus(notice = "无法保存恢复状态，暂存件已移除。请检查本机空间后重新选择备份。")
        }
        return false
    }

    suspend fun cancelPendingRestore(stamp: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(restoreLock) {
            if (status.value.stamp != stamp) return@synchronized false
            val saved = clearPending(null)
            if (saved) RestoreSourceCopy.discard(File(context.filesDir, STAGING_NAME))
            saved
        }
    }

    private fun reportRestore(message: String) {
        prefs().edit().putString(KEY_RESULT, message).apply()
        status.value = RestoreStatus(notice = message)
    }

    /** 必须在首次开 Room 前执行。先同步消费一次授权，重启和复检失败都不能再次触发换库。 */
    fun applyPendingRestore(): Boolean = synchronized(restoreLock) {
        val target = context.getDatabasePath(AppDatabase.DB_NAME)
        // 上次可能已消费标记，死在两次改名中间。即使没有待办也要把旧库和旁挂文件一起救回。
        if (LibrarySwap.recoverOrphanedBefore(target)) {
            Log.w(TAG, "上次换库被中断，已找回原库")
        }
        val path = prefs().getString(KEY_PENDING, null) ?: return false
        val label = status.value.stamp?.takeIf { it.isNotEmpty() }
            ?.let { "「${LibraryBackupGate.readableStamp(it)}」" } ?: "所选备份"
        if (!clearPending("${label}的恢复未确认完成，请检查片库。不会自动重试。")) return false
        val staged = File(context.filesDir, STAGING_NAME)
        if (path != staged.absolutePath || !staged.isFile || staged.length() == 0L) {
            reportRestore("${label}的暂存件缺失或无效，未换库。不会自动重试，请重新选择备份。")
            return false
        }
        val startAt = System.currentTimeMillis()
        return when (val outcome = LibrarySwap.swap(staged, target, ::recheckStagedForRestore)) {
            is LibrarySwap.Result.Swapped -> {
                // 旧库三件（主库 + WAL + SHM）已由 swap 一起挪到 before 上，这里按约定收走退路；
                // 删不掉只是多留一份旧库，不会再被 SQLite 关联到新库
                val before = File(target.parentFile, LibrarySwap.BEFORE_NAME)
                before.delete()
                File("${before.path}-wal").delete()
                File("${before.path}-shm").delete()
                // target 侧正常已无旧 sidecar；真出现说明 swap 契约被破坏，留痕并清掉
                for (suffix in listOf("-wal", "-shm")) {
                    val leftover = File("${target.path}$suffix")
                    if (leftover.exists()) {
                        Log.e(TAG, "换库后 target 仍残留 $suffix，已清理（不应发生）")
                        leftover.delete()
                    }
                }
                RestoreSourceCopy.discard(staged)
                reportRestore("已从${label}恢复片库和观看记录。")
                // 换完库把开机迁移的 marker 抹掉，让它们在这份恢复来的库上补跑一遍——
                // 与路线 A"卸载重装"后的语义一致（卸载本来就会清掉 marker）
                resetMigrationMarkers()
                // 进度跟着备份一起回来了，"片库坏过一场"这笔账就清了：横幅收掉、采集解禁。
                // 放在这里而不是设置页的按键上——恢复真正生效是在下一次开库前，那一刻才算处置完
                LibraryRecovery.acknowledge(context)
                Log.i(
                    TAG,
                    "片库恢复完成（耗时 ${System.currentTimeMillis() - startAt}ms）：" +
                        "${target.name} ${target.length()} B，${CatalogMigrations.ALL.size} 条开机迁移待重跑"
                )
                true
            }

            is LibrarySwap.Result.Refused, is LibrarySwap.Result.Failed -> {
                Log.e(TAG, "片库恢复未完成：$outcome")
                runCatching { File("${target.path}.restoring").delete() }
                RestoreSourceCopy.discard(staged)
                val reason = if (outcome is LibrarySwap.Result.Refused) "未通过复检" else "换库失败"
                reportRestore("$label$reason。不会自动重试，请检查片库后重新选择备份。")
                false
            }
        }
    }

    /**
     * 盖库前的内容级复检。暂存时跑过的五道闸在这里按"现在盘上的字节"重跑：
     * 前 16 字节是不是 SQLite → 开库跑 `PRAGMA integrity_check` → `room_master_table.identity_hash`
     * 与**本机库**是否一致（对不上时 Room 会崩在换库之后的开库那一刻，那时已经不可逆）。
     *
     * 坏库在 Android `SQLiteDatabase` 上表现为开库/查表当场抛异常，不是返回一行非 ok，
     * 所以整段必须 `runCatching`：抛异常与 false 同等拒绝——拒绝只是这次不换库，异常穿出去会打死启动路径。
     */
    private fun recheckStagedForRestore(staged: File): Boolean = runCatching {
        if (!hasSqliteHeader(staged)) {
            Log.e(TAG, "恢复前复检拒绝：暂存库没有 SQLite 文件头")
            return@runCatching false
        }
        val expected = onDiskIdentityHash()
        if (expected == null) {
            // 本机库不存在/打不开时"指纹对不上"这句话是错的：必须单独记，免得负向轮归错因
            Log.e(TAG, "恢复前复检拒绝：本机库指纹读不到（本机库不存在或打不开），无法确认 schema")
            return@runCatching false
        }
        openReadonly(staged).use { db ->
            val integrity = db.scalarText("PRAGMA integrity_check")
            val hash = db.scalarText(LibraryBackupGate.IDENTITY_HASH_SQL)
            val verdict = LibraryBackupGate.restoreVerdict(
                filePresent = staged.exists(),
                canRead = staged.canRead(),
                sqliteHeaderOk = true,
                integrityOk = integrity == "ok",
                schemaHashOk = hash == expected
            )
            if (verdict != RestoreVerdict.OK) {
                Log.e(TAG, "恢复前复检拒绝：$verdict（integrity=$integrity）")
            }
            verdict == RestoreVerdict.OK
        }
    }.getOrElse {
        Log.e(TAG, "恢复前复检抛异常，按拒绝处理", it)
        false
    }

    private fun resetMigrationMarkers() {
        // 与执行侧共用同一份清单，顺序与条数都从 CatalogMigrations 派生
        CatalogMigrations.ALL.forEach { it.reset(context) }
        // 恢复来的库带着旧设备的复查游标；不清掉，这台机器以后新采的条目全落在游标下面
        ReviewCursor.clear(prefs())
    }

    // ---- 落点与权限 ----

    /**
     * 候选落点按"能不能当迁移介质"排：U 盘卷根 → U 盘应用目录 → 本机存储根 → 本机应用目录。
     *
     * 卷根只有 legacy 外部存储（Android 9 及以下）写得进去，好处是文件管理器看得见、卸载也不跟着删；
     * Android 10+ 在 U 盘上只剩应用目录这一处能写（不需要任何权限），路径藏在
     * Android/data/包名/files/redtv 下面——志愿者不用看得见，两台盒子跑的是同一个包，
     * 同一个 U 盘插过去就是这个路径，导出→拔盘→插新盒→恢复照样走得通。
     */
    private fun candidateVolumes(): List<Volume> {
        val out = ArrayList<Volume>()
        // getExternalFilesDirs 的 0 号是主外部存储，1 号往后才是可插拔卷（U 盘、移动硬盘）
        val removable = runCatching { context.getExternalFilesDirs(null).drop(1).filterNotNull() }
            .getOrDefault(emptyList())
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            removable.mapNotNull { volumeRootOf(it) }.forEach {
                out += Volume(File(it, LibraryBackupGate.DIR_NAME), "U 盘", portable = true)
            }
        }
        removable.forEach {
            out += Volume(File(it, LibraryBackupGate.DIR_NAME), "U 盘（应用目录）", portable = false)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            @Suppress("DEPRECATION")
            runCatching { Environment.getExternalStorageDirectory()?.absolutePath }
                .getOrNull()?.takeIf { it.isNotEmpty() }
                ?.let { out += Volume(File(it, LibraryBackupGate.DIR_NAME), "本机存储", portable = true) }
        }
        runCatching { context.getExternalFilesDir(LibraryBackupGate.DIR_NAME) }
            .getOrNull()
            ?.let { out += Volume(it, "本机（应用目录）", portable = false) }
        return out.distinctBy { it.dir.absolutePath }
    }

    /** .../Android/data/包名/files 退到卷根（/storage/xxxx-xxxx）；认不出这个形状就返回 null */
    private fun volumeRootOf(appDir: File): String? =
        appDir.absolutePath.substringBeforeLast("/Android/data/", "").takeIf { it.isNotEmpty() }

    private fun destination(volumes: List<Volume>, requested: Volume? = null): LibraryBackupGate.Destination {
        val db = context.getDatabasePath(AppDatabase.DB_NAME)
        // checkpoint 之后 WAL 要并入主文件。扫描与动笔前按同一口径预留空间。
        val size = db.length()
        val required = if (size > 0) {
            size + File("${db.path}-wal").length() + LibraryBackupGate.exportSpaceMargin(size)
        } else 0L
        return LibraryBackupGate.destination(volumes, required, requested) {
            if (probeWritable(it.dir)) runCatching { it.dir.usableSpace }.getOrDefault(0L) else null
        }
    }

    /** mkdirs 成功不代表写得进去（只读挂载、权限没给），所以要真落一个探针文件 */
    private fun probeWritable(dir: File): Boolean = runCatching {
        if (!dir.exists() && !dir.mkdirs()) return@runCatching false
        val probe = File.createTempFile(".redtv-", ".probe", dir)
        try {
            probe.writeText("1")
        } finally {
            probe.delete()
        }
        true
    }.getOrDefault(false)

    /** API 23~28 才有"运行时申请存储权限"这回事：更早装机即给，更晚这条权限已经不给外部目录了 */
    fun needsRuntimePermission(): Boolean = Build.VERSION.SDK_INT in 23..28

    fun hasStoragePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED

    private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- SQLite 小工具 ----
    // 外来文件用平台 SQLiteDatabase 直开：androidx 的 FrameworkSQLiteDatabase.wrap 是内部 API，
    // 而走 SupportSQLiteOpenHelper 会把 user_version 改写成回调里那个版本号，Room 之后开库就判成版本漂移。

    // 必须挂空实现的 errorHandler：3 参重载会回落 DefaultDatabaseErrorHandler，
    // 它在 PRAGMA integrity_check 撞到 corrupt 时会直接删掉数据库文件——坏暂存件会在
    // 复检途中被销毁（第二次开机就变成"暂存文件不见了"），本机库也会在留证之前被删。
    private fun openReadonly(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.path, null,
        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        LibraryIntegrity.NO_DELETION_HANDLER
    )

    private fun openReadwrite(file: File): SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.path, null,
        SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        LibraryIntegrity.NO_DELETION_HANDLER
    )

    /**
     * 两套 SQLite 包装（androidx [SupportSQLiteDatabase] / 平台 [SQLiteDatabase]）共用的取行原语。
     *
     * 收单动机（BK-6 历史现场）：`checkpointVerified`/`scalar`/`scalarText` 此前在两套包装里各写一遍，
     * 尤其 checkpoint 的 `(busy, log, checkpointed)` 判读被抄了两遍——任一侧改动就会让另一侧静默漂移。
     * 判据唯一来源仍是 [LibraryBackupGate.checkpointComplete]，这里把它收敛到 [RowProbe.checkpointVerified]
     * 一处默认实现；两个适配器只供各自的 query/rawQuery 差异，不再各写一遍判读。
     */
    private interface RowProbe {
        fun scalarInt(sql: String, vararg args: String): Int
        fun scalarText(sql: String): String?

        /** 读结果行的整数列（wal_checkpoint 的 busy/log/checkpointed）；无行返回 null */
        fun firstRowInts(sql: String): IntArray?

        /**
         * 把 WAL 尾帧压回主库文件再拷走；只拷主文件会拿到一份缺最近写入的库。
         * 库被读事务占着时 PRAGMA 不抛错、返回 busy=1，结果行必须过 [LibraryBackupGate.checkpointComplete]：
         * 判读只此一份，异常或读不到行一律按"未并成"处理。
         */
        fun checkpointVerified(): Boolean = runCatching {
            val row = firstRowInts("PRAGMA wal_checkpoint(TRUNCATE)")
            row != null && row.size >= 3 &&
                LibraryBackupGate.checkpointComplete(row[0], row[1], row[2])
        }.getOrDefault(false)
    }

    /** androidx SupportSQLiteDatabase 侧适配器：取行走 query(...) */
    private class SupportRowProbe(private val db: SupportSQLiteDatabase) : RowProbe {
        override fun scalarInt(sql: String, vararg args: String): Int =
            db.query(sql, if (args.isEmpty()) emptyArray() else args).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }

        override fun scalarText(sql: String): String? =
            db.query(sql).use { if (it.moveToFirst()) it.getString(0) else null }

        override fun firstRowInts(sql: String): IntArray? =
            db.query(sql).use {
                if (!it.moveToFirst()) null else IntArray(it.columnCount) { i -> it.getInt(i) }
            }
    }

    /** 平台 SQLiteDatabase 侧适配器（暂存库那条路）：取行走 rawQuery(...) */
    private class FrameworkRowProbe(private val db: SQLiteDatabase) : RowProbe {
        override fun scalarInt(sql: String, vararg args: String): Int =
            db.rawQuery(sql, if (args.isEmpty()) null else args).use {
                if (it.moveToFirst()) it.getInt(0) else 0
            }

        override fun scalarText(sql: String): String? =
            db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getString(0) else null }

        override fun firstRowInts(sql: String): IntArray? =
            db.rawQuery(sql, null).use {
                if (!it.moveToFirst()) null else IntArray(it.columnCount) { i -> it.getInt(i) }
            }
    }

    // 下面这组成员扩展函数保持原有调用点（db.scalar / db.scalarText / db.checkpointVerified）逐字不变，
    // 只是各自把取行交给对应适配器；判读已收进 RowProbe.checkpointVerified，这里不再重复。
    private fun SupportSQLiteDatabase.checkpointVerified(): Boolean = SupportRowProbe(this).checkpointVerified()

    private fun SupportSQLiteDatabase.scalar(sql: String, vararg args: String): Int =
        SupportRowProbe(this).scalarInt(sql, *args)

    private fun SupportSQLiteDatabase.scalarText(sql: String): String? = SupportRowProbe(this).scalarText(sql)

    private fun SQLiteDatabase.scalar(sql: String, vararg args: String): Int =
        FrameworkRowProbe(this).scalarInt(sql, *args)

    private fun SQLiteDatabase.scalarText(sql: String): String? = FrameworkRowProbe(this).scalarText(sql)

    // updateRetag 不成对、不在收单范围，仍直接走 execSQL
    private fun SQLiteDatabase.updateRetag(localDeviceId: String) {
        execSQL(LibraryBackupGate.RETAG_PROGRESS_SQL, arrayOf(localDeviceId, localDeviceId))
    }

    private fun SQLiteDatabase.checkpointVerified(): Boolean = FrameworkRowProbe(this).checkpointVerified()

    /** 不靠"打开会抛异常"来判类型：前 16 字节就是 SQLite 的魔数 */
    private fun hasSqliteHeader(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(SQLITE_MAGIC.size)
            if (input.read(head) != SQLITE_MAGIC.size) return@runCatching false
            head.contentEquals(SQLITE_MAGIC)
        }
    }.getOrDefault(false)

    companion object {
        private const val TAG = "LibraryBackup"
        private const val PREFS = "redtv"

        /** 与 DeviceId 同一个 prefs 文件：恢复待办和设备号摆在一起，翻一处就看得全 */
        private const val KEY_PENDING = "pending_restore"
        private const val KEY_PENDING_STAMP = "pending_restore_stamp"
        private const val KEY_RESULT = "restore_result"
        private const val STAGING_NAME = "redtv-restore-staging.db"
        private const val PART_SUFFIX = ".part"

        /** checkpoint 是"等读事务让路"的事：被占着就歇一下再试，试满还不行宁可整单失败 */
        private const val CHECKPOINT_ATTEMPTS = 3
        private const val CHECKPOINT_RETRY_DELAY_MS = 250L

        /** 导出空间余量改由 LibraryBackupGate.exportSpaceMargin 按库大小比例计算（P3-1），
         *  此处不再保留固定常量，避免与比例口径分叉。 */

        private val STAMP = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        private val SQLITE_MAGIC = "SQLite format 3".toByteArray() + 0.toByte()
    }
}
