package com.redtv.tv.core.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface TargetDao {
    @Query("SELECT * FROM tb_target_list WHERE status = 1 ORDER BY sort_order ASC LIMIT :limit")
    suspend fun getFeatured(limit: Int): List<TargetVideoEntity>
}
