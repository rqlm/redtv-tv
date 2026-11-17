package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceSiteDao {
    @Query("SELECT * FROM tb_source_site WHERE status = 1 ORDER BY id")
    suspend fun getAllActive(): List<SourceSiteEntity>

    /** 备用源名单：详情页排线路时要按「非备用在前」分两段，源表就十几行，一次读进内存够了 */
    @Query("SELECT id FROM tb_source_site WHERE role = 1")
    suspend fun getBackupIds(): List<Long>

    /**
     * 补种判缺用：全表地址，不按 status 过滤——用户停用过的源行还在（status=0），
     * 按活跃源判缺会把它当"没有"再补一行，等于把用户停用的源复活。大小写/空白归一在调用方做。
     */
    @Query("SELECT api_url FROM tb_source_site")
    suspend fun getAllApiUrls(): List<String>

    /** 站点角色标定用：全表行（含停用行）。标定只改 role 不动 status */
    @Query("SELECT * FROM tb_source_site")
    suspend fun getAll(): List<SourceSiteEntity>

    /** 站点角色标定用：把指定行标为备用源，返回更新行数 */
    @Query("UPDATE tb_source_site SET role = 1 WHERE id IN (:ids)")
    suspend fun markAsBackup(ids: List<Long>): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(sites: List<SourceSiteEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(site: SourceSiteEntity): Long
}

