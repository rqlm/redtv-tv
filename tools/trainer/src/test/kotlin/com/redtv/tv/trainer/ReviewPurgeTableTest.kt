package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 派生表是装机清退的唯一依据（spec §7.1/§10.2）：能重放、能验真、坏了能指到行 */
class ReviewPurgeTableTest {

    private fun p(title: String, year: String? = "2020") = TitleYearPair(title, year)

    @Test
    fun `表头固定且两次派生逐字节相同`() {
        val a = ReviewPurgeTable.derive(listOf(p("乙亥"), p("甲子", "1990"), p("丙午", null)))
        val b = ReviewPurgeTable.derive(listOf(p("丙午", null), p("甲子", "1990"), p("乙亥")))
        assertEquals(a, b)
        assertEquals(ReviewPurgeTable.HEADER, a.split("\n").first())
    }

    @Test
    fun `按折叠键排序`() {
        val lines = ReviewPurgeTable.derive(listOf(p("乙亥"), p("甲子"))).trimEnd().split("\n").drop(1)
        val keys = lines.map { mergeKey(it.substringBefore('\t'), it.substringAfter('\t').ifBlank { null }) }
        assertEquals(keys.sorted(), keys)
    }

    @Test
    fun `同名同年折叠成一行`() {
        val t = ReviewPurgeTable.derive(listOf(p("重复的"), p("重复的"), p("另一个", "1990")))
        assertEquals(2, t.trimEnd().split("\n").drop(1).size)
    }

    @Test
    fun `表里不带时间戳也不带裁决理由`() {
        val body = ReviewPurgeTable.derive(listOf(p("一条", "1961"))).split("\n").drop(1)
        assertEquals("一条\t1961", body.first())
    }

    @Test
    fun `题名带制表符或换行拒绝派生`() {
        listOf(p("有\t制表"), p("有\n换行")).forEach { bad ->
            val e = runCatching { ReviewPurgeTable.derive(listOf(bad)) }.exceptionOrNull()
            assertTrue("应该拒绝 ${bad.title}", e is IllegalArgumentException)
        }
    }

    @Test
    fun `解析跳过注释空行并要求恰好两列`() {
        val text = ReviewPurgeTable.HEADER + "\n\n一条活着的\t2020\n"
        val ok = ReviewPurgeTable.parse(text, "test.tsv")
        assertEquals(1, ok.size)
        assertEquals("一条活着的", ok.first().title)
        assertEquals("2020", ok.first().year)
        val one = runCatching {
            ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n只有题名\n", "test.tsv")
        }.exceptionOrNull()
        assertTrue("缺一列要报错", one is IllegalArgumentException)
        assertTrue(one!!.message!!.contains("第 2 行"))
        val three = runCatching {
            ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n甲\t2020\t多一列\n", "test.tsv")
        }.exceptionOrNull()
        assertTrue("多一列也要报错", three is IllegalArgumentException)
    }

    @Test
    fun `空年份读成 null 且归一为空的题名报错`() {
        val rows = ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n任意年份的\t\n", "test.tsv")
        assertEquals(1, rows.size)
        assertEquals(null, rows.first().year)
        val blank = runCatching {
            ReviewPurgeTable.parse(ReviewPurgeTable.HEADER + "\n《》\t2020\n", "test.tsv")
        }.exceptionOrNull()
        assertTrue("归一后空的题名必须报错", blank is IllegalArgumentException)
    }

    @Test
    fun `重复行折叠但行数不变`() {
        val dup = ReviewPurgeTable.HEADER + "\n甲\t2020\n甲\t2020\n"
        assertEquals(1, ReviewPurgeTable.parse(dup, "test.tsv").size)
    }

    @Test
    fun `派生再解析回同一批键`() {
        val src = listOf(p("甲"), p("乙", "1990"), p("丙", null))
        val back = ReviewPurgeTable.parse(ReviewPurgeTable.derive(src), "test.tsv")
        assertEquals(src.map { mergeKey(it.title, it.year) }.sorted(), back.map { mergeKey(it.title, it.year) }.sorted())
    }

    @Test
    fun `漂移能指到第一处不同的行号`() {
        val good = ReviewPurgeTable.derive(listOf(p("乙"), p("丙"), p("甲")))
        assertNull(ReviewPurgeTable.drift(good, good))
        val lines = good.split("\n")
        // 只替换第 2 行正文（排序按码位，汉字先后不由我们指定，这里不依赖具体题名）
        val tampered = (listOf(lines[0]) + listOf("冒名\t1999") + lines.drop(2)).joinToString("\n")
        val where = ReviewPurgeTable.drift(tampered, good)
        assertTrue("应指出第 2 行，实际：$where", where != null && where!!.contains("第 2 行"))
    }

    @Test
    fun `盘上没有派生表也是一种漂移`() {
        assertTrue(ReviewPurgeTable.drift(null, ReviewPurgeTable.derive(emptyList())) != null)
    }

    @Test
    fun `派生表为空时只剩表头`() {
        assertEquals(ReviewPurgeTable.HEADER + "\n", ReviewPurgeTable.derive(emptyList()))
    }

    @Test
    fun `行数不同也报漂移`() {
        val b = ReviewPurgeTable.derive(listOf(p("甲"), p("乙")))
        // 盘上是应派生表的前缀（少最后一行正文）才走「行数不同」分支；
        // 同一行号上内容就不同时报「第 N 行不一致」，那也是真差异，由上一条用例覆盖
        val where = ReviewPurgeTable.drift(b.substringBeforeLast("\n"), b)
        assertTrue("实际：$where", where != null && where!!.contains("行数不同"))
        assertFalse(ReviewPurgeTable.drift(b, b) != null)
    }
}
