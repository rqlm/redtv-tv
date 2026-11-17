package com.redtv.tv.core.data

import coil.Coil
import com.redtv.tv.core.data.local.AppDatabase
import java.io.File

/**
 * 设置页（P2-1 拆分）：源站列表、存储统计、图片缓存清理。
 */
internal class SettingsRepository(context: android.content.Context) : RepositorySupport(context) {

    /** 设置页：影视接口 */
    suspend fun getSourceSites(): Result<List<SourceSiteDto>> = ioResult("getSourceSites") {
        db.sourceSiteDao().getAllActive().map { SourceSiteDto(id = it.id, name = it.name, apiUrl = it.apiUrl) }
    }

    /** 设置页：存储 */
    suspend fun getStorageStats(): Result<StorageDto> = ioResult("getStorageStats") {
        StorageDto(imageCacheBytes = dirSizeBytes(imageCacheDir()), libraryBytes = libraryBytes())
    }

    /**
     * 只清海报图片缓存。数据库文件是片库本身（唯一一份，重装就没了），绝不能混进"清理缓存"。
     * 走 Coil 自己的 DiskCache.clear()，它同时维护缓存索引；索引不在才退化成直接删目录。
     */
    suspend fun clearImageCache(): Result<Unit> = ioResult("clearImageCache") {
        val cache = Coil.imageLoader(context).diskCache
        if (cache != null) cache.clear() else imageCacheDir().deleteRecursively()
        Unit
    }

    /** Coil 默认落在 cacheDir/image_cache；拿不到它的目录对象时按同一个约定名兜底 */
    private fun imageCacheDir(): File =
        Coil.imageLoader(context).diskCache?.directory?.toFile()
            ?: File(context.cacheDir, "image_cache")

    private fun libraryBytes(): Long {
        val base = context.getDatabasePath(AppDatabase.DB_NAME)
        return listOf(base, File("${base.path}-wal"), File("${base.path}-shm")).sumOf { it.length() }
    }

    private fun dirSizeBytes(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
}