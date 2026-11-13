package com.redtv.tv.core.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 两套 SQLite 包装收单的源码守卫。
 *
 * BK-6 的历史现场就是这条链：`SupportSQLiteDatabase` 与平台 `SQLiteDatabase` 各写一份
 * `checkpointVerified`/`scalar`/`scalarText`，而 checkpoint 的 `(busy, log, checkpointed)` 判读
 * 也被抄了两遍。收单成一个 `RowProbe` + 两个适配器之后，判据（`LibraryBackupGate.checkpointComplete`）
 * 在本文件里只许有一个调用点、水位线那句 PRAGMA 只许出现一次——谁再把判据复制回某一侧，这里先红。
 *
 * 用源码文本而不是行为断言来守：`RowProbe` 是 Android 类里的私有嵌套类型，JVM 单测碰不到它
 * （本仓 composable/Android 接线没有 JVM 测试基建，见 Global Constraints #8），
 * 与 BlockedRowsSqlTest 的 Daos 谓词守卫同一手法。判据本身的语义由 LibraryBackupGateTest 直接钉。
 */
class LibraryBackupRowProbeGuardTest {

    private val source: String = listOf(
        "src/main/java/com/redtv/tv/core/data/LibraryBackup.kt",
        "app/src/main/java/com/redtv/tv/core/data/LibraryBackup.kt"
    ).map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
        ?: error("找不到 LibraryBackup.kt，守卫失效")

    @Test
    fun `checkpoint 判据在本文件只许有一个调用点`() {
        val calls = Regex(Regex.escape("LibraryBackupGate.checkpointComplete(")).findAll(source).count()
        assertEquals(
            "checkpointComplete 只能被 RowProbe 的默认实现调用一次；两套包装各调一次就是 BK-6 的复制现场",
            1, calls
        )
    }

    @Test
    fun `水位线那句 PRAGMA 只许出现一次`() {
        val n = Regex(Regex.escape("PRAGMA wal_checkpoint(TRUNCATE)")).findAll(source).count()
        assertEquals("wal_checkpoint 的取行只应集中在 RowProbe.checkpointVerified 一处", 1, n)
    }

    @Test
    fun `两套包装各自走一个 RowProbe 适配器`() {
        assertTrue("RowProbe 接口没定义", source.contains("interface RowProbe"))
        val adapters = Regex(""":\s*RowProbe\b""").findAll(source).count()
        assertEquals("只许两个适配器（SupportSQLiteDatabase / SQLiteDatabase 各一个）实现 RowProbe", 2, adapters)
    }
}
