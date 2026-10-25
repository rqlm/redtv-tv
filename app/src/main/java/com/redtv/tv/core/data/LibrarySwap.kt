package com.redtv.tv.core.data

import java.io.File
import java.io.FileOutputStream

/**
 * 把校验过的暂存库盖到本机库上的那一步。只碰 [File] 和注入的复检 lambda，JVM 单测能逐字节验。
 *
 * 顺序是这次修复的核心：**复检 → 拷贝并 sync + 长度比对 → 旧库三件（主库 + WAL + SHM）一起改名 →
 * 新库改名落位**。旧实现是"拷完直接 delete 原库再改名"，一旦暂存件在盘上躺坏了（暂存时那五道闸只管那一刻），
 * 本机唯一一份片库在 delete 之后就没有了。这里原库只改名不删除，改名落位失败还能按原路复原；
 * 只有 [Result.Swapped] 返回后，才由调用方删掉 `before` 这份退路。
 *
 * sidecar 必须跟着主库走：SQLite 的 WAL 按文件名关联主库、不校验主库身份，
 * 旧 WAL 若留在 target 旁边，下一次开库会把旧库的尾帧重放到新库上（换库链路唯一的损坏面）。
 */
internal object LibrarySwap {

    /** 原库换下来的名字：与 target 同目录，调用方成功后才删 */
    const val BEFORE_NAME = "redtv.db.before-restore"

    sealed class Result {
        /** 新库已落位；原库在 before 上，等调用方处置 */
        object Swapped : Result()

        /** 内容复检没过（含复检抛异常）：一个字节都没动，标记留给调用方保留 */
        data class Refused(val why: String) : Result()

        /** 复检过了但落盘/改名失败：原库已复原或仍留在 before 上，原因必须能说出来 */
        data class Failed(val why: String) : Result()
    }

    fun swap(
        staged: File,
        target: File,
        recheck: (File) -> Boolean,
        beforeName: String = BEFORE_NAME
    ): Result {
        // 长度基准在复检之前取：复检读完到拷贝完成之间暂存件若被截短（拔盘、并发重写），
        // 拷出来的副本会比"通过复检的那一份"短，必须当场拒掉
        val expected = staged.length()
        if (!staged.exists() || expected <= 0L) return Result.Refused("暂存库不存在或为空")

        // Android 上坏库不是返回 false，而是开库/查表当场抛；异常与 false 同等拒绝，且不许穿出去
        val passed = runCatching { recheck(staged) }.getOrElse { e ->
            return Result.Refused("内容复检抛异常：${e.message ?: e.javaClass.simpleName}")
        }
        if (!passed) return Result.Refused("内容复检未通过")

        target.parentFile?.mkdirs()
        val preparing = File("${target.path}.restoring")
        val before = File(target.parentFile, beforeName)

        val copyError = runCatching { copySynced(staged, preparing) }.exceptionOrNull()
        if (copyError != null) {
            preparing.delete()
            return Result.Failed("拷贝暂存库失败：${copyError.message ?: copyError.javaClass.simpleName}")
        }
        val copied = preparing.length()
        if (copied != expected) {
            // 半份副本比没有副本更坏：它顶着一个可信的名字，内容却只有半份
            preparing.delete()
            return Result.Failed("副本字节数对不上：$copied ≠ $expected")
        }

        val hadTarget = target.exists()
        // 旧库是"主库 + WAL/SHM"三件套，sidecar 必须先跟着主库一起挪走：
        // 留在 target 这个名字上，SQLite 会把旧库的尾帧接到新库上
        if (!moveSidecars(target, before)) {
            preparing.delete()
            return Result.Failed("旧库 WAL/SHM 挪到 $beforeName 失败，本次不覆盖")
        }
        if (hadTarget && !target.renameTo(before)) {
            // 主库没挪成，sidecar 也得按原路回去，否则旧库少了尾帧
            moveSidecars(before, target)
            preparing.delete()
            return Result.Failed("原库改名到 $beforeName 失败，本次不覆盖")
        }
        if (!preparing.renameTo(target)) {
            // 原库已从 target 挪走：必须按原路改回来，否则这次失败会把本机库弄丢
            val restored = hadTarget && runCatching { before.renameTo(target) }.getOrDefault(false)
            if (restored) moveSidecars(before, target)
            preparing.delete()
            val why = when {
                restored -> "新库改名落位失败，原库已复原"
                !hadTarget -> "新库改名落位失败，本机库原先不存在"
                else -> "新库改名落位失败，原库留在 ${before.path}"
            }
            return Result.Failed(why)
        }
        return Result.Swapped
    }

    /**
     * 两次改名之间进程死亡的现场复原。
     *
     * [swap] 的顺序是 `target → before`，再把新库 `preparing → target`。若进程恰好死在两次改名
     * 之间，盘上就是"target 缺失、原库停在 before"。这一步必须在 Room 开库前做：否则 Room 会当
     * 本机没有片库、另铺一份预置库，原库就永远 stranded 在 before 上。
     *
     * target 已存在（没中断过）或 before 不存在（没有可复原的东西）时都不动，返回 false。
     */
    fun recoverOrphanedBefore(target: File, beforeName: String = BEFORE_NAME): Boolean {
        if (target.exists()) return false
        val before = File(target.parentFile, beforeName)
        if (!before.exists()) return false
        if (!before.renameTo(target)) return false
        // WAL/SHM 跟着主库一起回来。搬不动时主库已经复原，最坏只是旧尾帧没接上，
        // 但它们绝不能留在 before 这个名字下（那才是会被误认成另一份库的隐患）
        moveSidecars(before, target)
        return true
    }

    /** 照 [LibrarySelfCheck.copyAside] 的口径：先 sync 再量长度。断电时副本还在页缓存里等于没复制 */
    private fun copySynced(source: File, dest: File) {
        source.inputStream().use { input ->
            FileOutputStream(dest).use { output ->
                input.copyTo(output, COPY_BUFFER_SIZE)
                output.flush()
                output.fd.sync()
            }
        }
    }

    /** 把 [from] 的两个 sidecar 改名到 [to]；任一失败就把已搬的回滚，调用方据此拒绝覆盖 */
    private fun moveSidecars(from: File, to: File): Boolean {
        val moved = mutableListOf<Pair<File, File>>()
        for (suffix in SIDECAR_SUFFIXES) {
            val src = File("${from.path}$suffix")
            if (!src.exists()) continue
            val dst = File("${to.path}$suffix")
            // to 侧若有上一轮残留，先清掉；清不掉就不搬，宁可拒绝这次覆盖
            if (dst.exists() && !dst.delete()) {
                rollbackSidecars(moved)
                return false
            }
            if (!src.renameTo(dst)) {
                rollbackSidecars(moved)
                return false
            }
            moved += src to dst
        }
        return true
    }

    private fun rollbackSidecars(moved: List<Pair<File, File>>) {
        moved.asReversed().forEach { (src, dst) -> runCatching { dst.renameTo(src) } }
    }

    private val SIDECAR_SUFFIXES = listOf("-wal", "-shm")

    private const val COPY_BUFFER_SIZE = 64 * 1024
}
