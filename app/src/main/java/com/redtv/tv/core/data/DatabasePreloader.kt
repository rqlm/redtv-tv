package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.core.data.local.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 预加载数据库工具：从 assets/sql/room_migration.sql 导入初始数据
 * 注意：当前版本仅预留接口，实际预打包需通过 Room Migration 或手动导入
 */
object DatabasePreloader {

    private const val ASSETS_SQL_PATH = "sql/room_migration.sql"

    /**
     * 检查是否存在预打包的 SQL 文件且数据库为空，若是则执行导入
     * 当前返回 false，表示使用在线采集方式
     */
    suspend fun preloadIfEmpty(context: Context): Boolean = withContext(Dispatchers.IO) {
        // TODO: 实现 assets SQL 文件导入逻辑
        // 当前方案：直接返回 false，让 DataInitializer 触发在线采集
        false
    }
}
