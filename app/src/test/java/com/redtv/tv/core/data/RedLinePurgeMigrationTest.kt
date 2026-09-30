package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清退/回滚表是手抄进代码的裁决结果，抄错就会在开机时静默删掉或捞回一部片 */
class RedLinePurgeMigrationTest {

    private fun key(entry: RedLinePurgeMigration.Entry) = "${entry.title}|${entry.year}"

    @Test
    fun `两张表各自无重复键`() {
        val purged = RedLinePurgeMigration.PURGES.map(::key)
        val restored = RedLinePurgeMigration.RESTORES.map(::key)
        assertEquals(purged.size, purged.distinct().size)
        assertEquals(restored.size, restored.distinct().size)
    }

    @Test
    fun `一部片不可能既被退回又被清退`() {
        val purged = RedLinePurgeMigration.PURGES.map(::key).toSet()
        val restored = RedLinePurgeMigration.RESTORES.map(::key).toSet()
        assertTrue(purged.intersect(restored).isEmpty())
    }

    @Test
    fun `每轮裁决的条目都要落在其中一张表里`() {
        // v1 判退 16 部（v2 退回 8 部、维持 8 部），v3 越界审查再加 3 部
        assertEquals(19, RedLinePurgeMigration.PURGES.size + RedLinePurgeMigration.RESTORES.size)
    }

    @Test
    fun `年份是四位数字`() {
        for (entry in RedLinePurgeMigration.PURGES + RedLinePurgeMigration.RESTORES) {
            assertTrue("${entry.title} 年份异常: ${entry.year}", Regex("\\d{4}").matches(entry.year))
        }
    }

    /** 两部迁移都是开机顺序跑，同一条目既被清退又被校正分类说明表抄串了 */
    @Test
    fun `清退表与分类校正表不相交`() {
        val purged = (RedLinePurgeMigration.PURGES + RedLinePurgeMigration.RESTORES).map(::key).toSet()
        val fixed = CategoryFixMigration.FIXES.map { "${it.title}|${it.year}" }.toSet()
        assertTrue(purged.intersect(fixed).isEmpty())
    }
}
