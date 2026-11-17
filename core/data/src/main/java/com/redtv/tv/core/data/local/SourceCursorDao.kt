package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * 采集水位线的读写。整表就几十行（站×分类），一个源进循环时一次读进内存，不必逐条查。
 */
@Dao
interface SourceCursorDao {
    @Query("SELECT * FROM tb_source_cursor")
    suspend fun getAll(): List<SourceCursorEntity>

    /**
     * 覆盖同一个「站×分类」。
     *
     * 用 REPLACE 而不是 Room 的 @Upsert：UPSERT 语法要 SQLite 3.24，Android 10 自带 3.22、
     * Android 9 自带 3.19，minSdk 又是 21，写成语法错误就等于每次采完一类都抛异常
     * （进度表的同款坑见 WatchProgressDao.reportMonotonic）。这一行只有我们自己会写，
     * 整行覆盖正是想要的语义，没有"只更新部分列"的需求。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cursor: SourceCursorEntity)
}
