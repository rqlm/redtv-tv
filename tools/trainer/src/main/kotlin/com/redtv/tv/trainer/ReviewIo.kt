package com.redtv.tv.trainer

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale

internal object ReviewIo {

    /**
     * 覆盖写一律「同目录临时文件 + fsync + 原子改名」：
     * 台账和派生表是清退依据，写到一半断电会留下半个表，比不写更糟。
     */
    fun atomicReplace(target: File, content: String) {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        try {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (e: AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    /** 把已备好的工作文件改名顶上目标；磁盘不支持原子改名时回落普通替换 */
    fun atomicReplaceFrom(target: File, source: File) {
        try {
            java.nio.file.Files.move(
                source.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (e: AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** 迁移幂等标记用的摘要；名字避开 `md5`——`TrainerSharedTest` 钉死全包只有一份 `md5` 定义 */
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            String.format(Locale.US, "%02x", it)
        }

    /** 台账 note 与卡片都要四位小数（spec §8.2/§9.1）：两位会把 0.998 与 0.992 印成同一个数，改判时就分不清是哪条 */
    fun formatScore(v: Double): String = String.format(Locale.US, "%.4f", v)
}
