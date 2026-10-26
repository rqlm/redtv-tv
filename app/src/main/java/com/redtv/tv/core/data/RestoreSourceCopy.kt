package com.redtv.tv.core.data

import java.io.File

/**
 * 把用户选中的备份（主库 + WAL）搬进暂存目录。
 *
 * 备份件可能是一次"整目录手抄"：最近一次 checkpoint 之后的写入都在 `-wal` 里，
 * 只搬主文件会静默丢尾部（进度、线路，甚至恢复时刚改的 device_id）。
 * `-shm` 是 SQLite 的索引缓存，不能跟着走——旧索引和新主库配错比没有更坏，SQLite 打开时会自建。
 */
internal object RestoreSourceCopy {

    fun copy(source: File, staged: File): Boolean {
        // 上一轮暂存留下的旁挂文件必须先清掉：SQLite 按文件名关联 WAL，不校验主库身份
        discard(staged)
        return runCatching {
            DurableCopy.copy(source, staged)
            val sourceWal = File("${source.path}-wal")
            if (sourceWal.exists() && sourceWal.length() > 0L) {
                DurableCopy.copy(sourceWal, File("${staged.path}-wal"))
            }
            true
        }.getOrElse {
            discard(staged)
            false
        }
    }

    fun discard(staged: File) {
        staged.delete()
        File("${staged.path}-wal").delete()
        File("${staged.path}-shm").delete()
    }
}
