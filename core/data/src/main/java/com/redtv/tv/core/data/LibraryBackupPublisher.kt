package com.redtv.tv.core.data

import com.redtv.tv.core.data.LibraryBackupGate.RestoreVerdict
import java.io.File
import java.io.IOException

/** 调用方持有 SpiderWriteGate。只在同一目录改名，断电或校验失败都不能顶掉旧备份。 */
internal object LibraryBackupPublisher {
    private val sidecars = listOf("-wal", "-shm", "-journal")

    fun publish(
        source: File,
        dir: File,
        second: String,
        verify: (File) -> RestoreVerdict,
        rename: (File, File) -> Boolean = File::renameTo
    ): String {
        for (n in 1..9999) {
            val stamp = "$second-${n.toString().padStart(4, '0')}"
            val dest = File(dir, LibraryBackupGate.fileName(stamp))
            val part = File(dir, "${dest.name}.part")
            val rejected = File(dir, "${dest.name}.rejected")
            if (dest.exists() || rejected.exists() || hasSidecars(dest) || hasSidecars(part)) continue
            if (!part.createNewFile()) continue
            DurableCopy.copy(source, part)
            val verdict = verify(part)
            if (verdict != RestoreVerdict.OK) {
                // 留痕失败时仍只有 .part，不能让未验证的字节出现在恢复列表里。
                runCatching { publishReserved(part, rejected, rename) }
                throw IOException("导出件自验未通过：$verdict")
            }
            try {
                publishReserved(part, dest, rename)
                return stamp
            } finally {
                if (part.exists()) part.delete()
            }
        }
        throw IOException("同一秒内没有可用的备份文件名")
    }

    private fun hasSidecars(file: File) = sidecars.any { File(file.path + it).exists() }

    private fun publishReserved(part: File, dest: File, rename: (File, File) -> Boolean) {
        // Android 的 rename 会替换已有文件。先独占创建空文件，挡住校验期间新出现的同名件。
        if (hasSidecars(dest) || !dest.createNewFile()) throw IOException("备份文件名已被占用")
        try {
            if (!rename(part, dest)) throw IOException("备份改名失败")
        } catch (e: Throwable) {
            if (dest.length() == 0L) dest.delete()
            throw e
        }
    }
}
