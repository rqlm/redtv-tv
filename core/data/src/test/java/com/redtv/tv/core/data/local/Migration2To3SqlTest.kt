package com.redtv.tv.core.data.local

import java.io.File
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 不碰设备：把预置片库复制一份，跑 V2→V3 那句 SQL，验默认值与老行可读 */
class Migration2To3SqlTest {

    @Test fun `加列后老行 mod1_state 一律是 1 且非空`() {
        val src = listOf("src/main/assets/redtv.db", "../../app/src/main/assets/redtv.db")
            .map(::File).firstOrNull { it.isFile } ?: error("找不到预置库 redtv.db")
        val tmp = File.createTempFile("mod1c-mig", ".db").apply { deleteOnExit() }
        src.copyTo(tmp, overwrite = true)
        DriverManager.getConnection("jdbc:sqlite:${tmp.absolutePath}").use { c ->
            val before = c.createStatement().executeQuery("SELECT COUNT(*) FROM tb_video").use { r ->
                r.next(); r.getInt(1)
            }
            c.createStatement().execute(AppMigrations.ADD_MOD1_STATE_SQL)
            c.createStatement().executeQuery(
                "SELECT COUNT(*) FROM tb_video WHERE mod1_state IS NULL OR mod1_state <> 1"
            ).use { r ->
                r.next(); assertEquals(0, r.getInt(1))
            }
            c.createStatement().executeQuery("PRAGMA table_info(tb_video)").use { r ->
                var notNull = -1
                var dflt: String? = null
                while (r.next()) {
                    if (r.getString("name") == "mod1_state") {
                        notNull = r.getInt("notnull")
                        dflt = r.getString("dflt_value")
                    }
                }
                assertEquals(1, notNull)
                assertEquals("1", dflt)
            }
            // 只证明"复制到的是真库"：不钉具体行数，片库行数随清退一直在动
            assertTrue("预置库副本没有行", before > 0)
        }
    }
}
