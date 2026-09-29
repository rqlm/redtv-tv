package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 清退表是手抄进代码的裁决结果，抄错就会在开机时静默删掉一部好片 */
class RedLinePurgeMigrationTest {

    @Test
    fun `清退表无重复键`() {
        val keys = RedLinePurgeMigration.PURGES.map { "${it.title}|${it.year}" }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `清退规模就是用户裁决的那 16 部`() {
        assertEquals(16, RedLinePurgeMigration.PURGES.size)
    }

    @Test
    fun `年份是四位数字`() {
        for (purge in RedLinePurgeMigration.PURGES) {
            assertTrue("${purge.title} 年份异常: ${purge.year}", Regex("\\d{4}").matches(purge.year))
        }
    }

    /** 两部迁移都是"先跑的先落地"，同一条目既被清退又被校正分类说明表抄串了 */
    @Test
    fun `清退表与分类校正表不相交`() {
        val purged = RedLinePurgeMigration.PURGES.map { "${it.title}|${it.year}" }.toSet()
        val fixed = CategoryFixMigration.FIXES.map { "${it.title}|${it.year}" }.toSet()
        assertTrue(purged.intersect(fixed).isEmpty())
    }
}
