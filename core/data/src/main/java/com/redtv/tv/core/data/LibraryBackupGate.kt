package com.redtv.tv.core.data

import com.redtv.tv.core.data.LibraryBackup.Failure
import com.redtv.tv.core.data.LibraryBackup.Volume

/**
 * 片库备份/恢复里不依赖 Android 的判断：哪些文件名算我们的备份、一份库能不能拿来覆盖本机、
 * 进度行要不要改设备号。单独建对象是因为真读写要 Context 和库文件，
 * JVM 单测碰不到，而这几条恰恰是"按错一下就再也回不来"的判断，必须钉住。
 */
object LibraryBackupGate {

    /** 外部存储上放备份的目录名（U 盘根下看得见的那个） */
    const val DIR_NAME = "redtv"

    /** 一次列出的备份上限：每条都要开库数活部数，列太长既慢也没人往下翻 */
    const val MAX_LISTED = 12

    /** 导出空间余量的下限：小库也至少留这么多，避免按比例算出过小的余量 */
    const val MIN_EXPORT_SPACE_MARGIN_BYTES = 4L * 1024 * 1024

    /** 导出空间余量的比例分母：十分之一。库越大，自验生成的 -wal/-shm 与文件系统开销越大 */
    const val EXPORT_SPACE_MARGIN_DENOMINATOR = 10L

    private val FILE_NAME = Regex("""redtv-(\d{8}-\d{4}(?:\d{2}-\d{4})?)\.db""")

    fun fileName(stamp: String): String = "redtv-$stamp.db"

    /**
     * 导出前的空间预检。写满盘时 [DurableCopy] 会在中途抛 IOException，用户只看到"这次没能导出来"，
     * 而真正原因是 U 盘放不下——不如在动笔前就拒绝并报出所需/可用。
     *
     * `requiredBytes <= 0` 视为源库还没准备好，不能当成"0 字节永远放得下"放行；
     * `availableBytes <= 0` 是读不到可用空间（无权限/卷异常），一律按不足处理。
     */
    fun spaceSufficient(requiredBytes: Long, availableBytes: Long): Boolean =
        requiredBytes > 0 && availableBytes >= requiredBytes

    /**
     * 导出空间余量（P3-1）。自验开库会生成 -wal/-shm，另留文件系统与改名开销。
     * 固定 4MB 在库较大时不够，改为按库大小取比例（十分之一），并保留下限，
     * 避免小库算出过小的余量。比例与下限都是纯函数，可在 JVM 单测直接断言。
     */
    fun exportSpaceMargin(dbBytes: Long): Long {
        val scaled = dbBytes / EXPORT_SPACE_MARGIN_DENOMINATOR
        return if (scaled > MIN_EXPORT_SPACE_MARGIN_BYTES) scaled else MIN_EXPORT_SPACE_MARGIN_BYTES
    }

    /**
     * 在可写落点里挑一个放得下的（P3-2）。传入每个可写卷的可用空间，返回选中的下标：
     * 优先返回**第一个**空间充足的卷；都不足时返回可用空间最大的那个下标（供 NO_SPACE 报数）。
     * 空列表返回 null（没有可写落点）。纯函数，不碰 Android。
     */
    fun pickWritableVolume(availableBytes: List<Long>, requiredBytes: Long): Int? {
        if (availableBytes.isEmpty()) return null
        availableBytes.forEachIndexed { i, avail ->
            if (spaceSufficient(requiredBytes, avail)) return i
        }
        return availableBytes.indexOf(availableBytes.max())
    }

    internal data class Destination(val volume: Volume?, val failure: Failure?)

    /** 扫描可以推荐其他卷。按下导出后只检查屏幕上那一处，连探写都不能改投别处。 */
    internal fun destination(
        volumes: List<Volume>,
        requiredBytes: Long,
        requested: Volume?,
        available: (Volume) -> Long?
    ): Destination {
        val writable = volumes.filter { requested == null || it == requested }
            .mapNotNull { volume -> available(volume)?.let { volume to it } }
        val pick = pickWritableVolume(writable.map { it.second }, requiredBytes)
            ?: return Destination(null, Failure.NO_TARGET)
        val (volume, free) = writable[pick]
        val failure = when {
            requiredBytes <= 0 -> Failure.LIBRARY_NOT_READY
            free < requiredBytes -> Failure.NO_SPACE(requiredBytes, free)
            else -> null
        }
        return Destination(volume, failure)
    }

    /** 文件名里的时刻。别人的 .db（TVBox 的、文件管理器顺手拷的）不该出现在恢复列表里，返回 null */
    fun stampOf(name: String): String? = FILE_NAME.matchEntire(name)?.groupValues?.get(1)

    /** 老备份精确到分钟。新备份保留秒和同秒序号，列表里的两份文件也能区分。 */
    fun readableStamp(stamp: String): String {
        if (stampOf(fileName(stamp)) == null) return stamp
        val minute = "${stamp.take(4)}-${stamp.substring(4, 6)}-${stamp.substring(6, 8)} " +
            "${stamp.substring(9, 11)}:${stamp.substring(11, 13)}"
        if (stamp.length == 13) return minute
        val ordinal = stamp.takeLast(4).toInt()
        return "$minute:${stamp.substring(13, 15)}" + if (ordinal > 1) " · 第${ordinal}份" else ""
    }

    /**
     * 恢复前的五道闸，顺序即优先级：前面任一道不过就不必再看后面。
     * schemaHashOk 专治"拿别的版本/别的 App 的库来覆盖"——identity_hash 对不上时 Room 会当场崩在启动路径，
     * 而那已经是覆盖之后了；必须在覆盖之前拒掉，因为覆盖是不可逆的。
     */
    fun restoreVerdict(
        filePresent: Boolean,
        canRead: Boolean,
        sqliteHeaderOk: Boolean,
        integrityOk: Boolean,
        schemaHashOk: Boolean
    ): RestoreVerdict = when {
        !filePresent -> RestoreVerdict.NO_FILE
        !canRead -> RestoreVerdict.NOT_READABLE
        !sqliteHeaderOk -> RestoreVerdict.NOT_SQLITE
        !integrityOk -> RestoreVerdict.CORRUPT
        !schemaHashOk -> RestoreVerdict.SCHEMA_MISMATCH
        else -> RestoreVerdict.OK
    }

    enum class RestoreVerdict { OK, NO_FILE, NOT_READABLE, NOT_SQLITE, CORRUPT, SCHEMA_MISMATCH }

    /**
     * 列表侧的判读。这里不做 integrity_check（那是恢复时的事），但 `identity_hash` 必须当场比：
     * 跨版本/别的 App 的库存进列表，用户按了恢复才发现版本不对，那时覆盖已经不可逆。
     */
    fun listingVerdict(
        filePresent: Boolean,
        canRead: Boolean,
        sqliteHeaderOk: Boolean,
        openOk: Boolean,
        schemaHashOk: Boolean
    ): RestoreVerdict = when {
        !filePresent -> RestoreVerdict.NO_FILE
        !canRead -> RestoreVerdict.NOT_READABLE
        !sqliteHeaderOk -> RestoreVerdict.NOT_SQLITE
        !openOk -> RestoreVerdict.CORRUPT
        !schemaHashOk -> RestoreVerdict.SCHEMA_MISMATCH
        else -> RestoreVerdict.OK
    }

    /**
     * 水位线重试：checkpoint 是"等读事务让路"的事，被占着时返回 busy=1 而不是抛错。
     * 成不成仍由 [checkpointComplete] 判读；这里只负责试几次、隔多久。
     * wait 做成参数只为单测能数清重试次数，生产恒走 Thread.sleep。
     */
    fun settle(
        attempts: Int,
        delayMs: Long,
        probe: () -> Boolean,
        wait: (Long) -> Unit = { Thread.sleep(it) }
    ): Boolean {
        require(attempts > 0) { "attempts must be > 0" }
        for (attempt in 1..attempts) {
            if (probe()) return true
            if (attempt < attempts) wait(delayMs)
        }
        return false
    }

    /**
     * 进度行的设备号改写。换到另一台机器恢复时，旧机器那套 device_id 会把"继续观看"和"已看完"
     * 整栏隔离掉（tb_watch_progress 是全库唯一带 device_id 的表，读路径一律按它过滤）。
     * 用 IS NOT 而不是 <>：后者遇到 device_id 为 NULL 的历史行会判成 unknown 而漏掉。
     */
    const val RETAG_PROGRESS_SQL =
        "UPDATE tb_watch_progress SET device_id = ? WHERE device_id IS NOT ?"

    /** 同一条判据的计数版：先数出要改几行，好在恢复完成后把数字摆给用户看 */
    const val RETAG_COUNT_SQL =
        "SELECT COUNT(*) FROM tb_watch_progress WHERE device_id IS NOT ?"

    /** 活片部数：与首页取片同一口径（清退过的墓碑和下架的都不算） */
    const val LIVE_COUNT_SQL = "SELECT COUNT(*) FROM tb_video WHERE status = 1 AND deleted = 0"

    const val PROGRESS_COUNT_SQL = "SELECT COUNT(*) FROM tb_watch_progress"

    /** 本机 Room 的 schema 指纹存在这张表里，恢复的库必须是同一份 schema 才敢换上去 */
    const val IDENTITY_HASH_SQL = "SELECT identity_hash FROM room_master_table LIMIT 1"

    /**
     * wal_checkpoint 结果行 (busy, log, checkpointed) 的判读：只有 busy=0 且帧全部并入
     * 主文件，拷出来的库才敢当备份交出去。忙或有帧没并回时它不抛错、只在结果行里说实话——
     * 不读这一行的导出会静默缺最近的写入（2026-10-11 现场：迁移后的回退与补种全丢）。
     */
    fun checkpointComplete(busy: Int, log: Int, checkpointed: Int): Boolean =
        busy == 0 && log == checkpointed
}
