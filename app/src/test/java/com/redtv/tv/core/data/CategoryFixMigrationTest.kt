package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 分类校正表的自校验：表是手抄进代码的，抄错一个字段就会在开机时静默改错片库 */
class CategoryFixMigrationTest {

    @Test
    fun `校正表无重复键`() {
        val keys = CategoryFixMigration.FIXES.map { "${it.title}|${it.year}" }
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `目标分类只能是片库在用的六个红色分类`() {
        val allowed = setOf("抗战", "谍战", "解放战争", "抗美援朝", "革命历史", "军旅", "年代")
        for (fix in CategoryFixMigration.FIXES) {
            assertTrue("${fix.title} → ${fix.category}", allowed.contains(fix.category))
        }
    }

    @Test
    fun `年份是四位数字`() {
        for (fix in CategoryFixMigration.FIXES) {
            assertTrue("${fix.title} 年份异常: ${fix.year}", Regex("\\d{4}").matches(fix.year))
        }
    }
}
