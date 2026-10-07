package com.redtv.tv.core.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 片单索引的判定核心（不碰 asset，喂内存行）。
 * 归一口径与简介闸门共用 SynopsisGate.normalize，所以繁简、标点差异在这里必须能对上。
 */
class DoubanDoulistTest {

    private fun indexOf(vararg rows: String): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        rows.forEach { DoubanDoulist.merge(out, it) }
        return out
    }

    @Test
    fun `同名同年算命中，同名不同年不算`() {
        val index = indexOf("\"亮剑\",\"2005\"", "\"风声\",\"2009\"")

        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("亮剑"), "2005", index))
        assertFalse(DoubanDoulist.matches(SynopsisGate.normalize("亮剑"), "1995", index))
        assertFalse(DoubanDoulist.matches(SynopsisGate.normalize("集结号"), "2005", index))
    }

    @Test
    fun `任何一边缺年份时，同名即命中`() {
        val noYearInList = indexOf("\"平原游击队\",\"\"")
        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("平原游击队"), "1955", noYearInList))
        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("平原游击队"), null, noYearInList))

        val noYearInDb = indexOf("\"平原游击队\",\"1955\"")
        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("平原游击队"), null, noYearInDb))
    }

    @Test
    fun `繁简与标点差异归一后仍能对上`() {
        val index = indexOf("\"平原游击队\",\"1955\"")

        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("《平原游击队》"), "1955", index))
        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("平原 游 击 队"), "1955", index))
    }

    @Test
    fun `缺列或空片名的脏行不进索引`() {
        val index = indexOf(
            "",
            "\"\",2005",
            "\"只有片名\""
        )

        assertEquals(emptyMap<String, Set<String>>(), index)
    }

    @Test
    fun `双引号包裹的转义引号按字面收下`() {
        val index = indexOf("\"她说\"\"继续\"\"\",\"2005\"")

        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("她说\"继续\""), "2005", index))
    }

    @Test
    fun `年份写得不像年份时按缺年份处理`() {
        val index = indexOf("\"未知年份的剧\",\"待上映\"")

        assertTrue(DoubanDoulist.matches(SynopsisGate.normalize("未知年份的剧"), "2011", index))
    }
}
