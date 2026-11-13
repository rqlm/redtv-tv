package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 两份外部证据各算各的（spec §7.2 的证据缺口）：在片单 ≠ 保留理由，简介总表是另一条独立证据 */
class EvidenceIndexTest {

    private fun index() = EvidenceIndex(
        doulistYears = mapOf("战争风云" to setOf("2020"), "无年份的" to setOf("")),
        synopsisKeys = setOf("战争风云", "只有长简介")
    )

    @Test
    fun `同名且年份相同算片单命中`() {
        assertTrue(index().doubanListed("战争风云", "2020"))
    }

    @Test
    fun `同名但片单记的是别的年份不算命中`() {
        assertFalse(index().doubanListed("战争风云", "1990"))
    }

    @Test
    fun `片单没记年份时同名即命中`() {
        assertTrue(index().doubanListed("无年份的", "2026"))
    }

    @Test
    fun `条目自己没年份或年份非法时只要同名即命中`() {
        assertTrue(index().doubanListed("战争风云", null))
        assertTrue(index().doubanListed("战争风云", "不对的年份"))
    }

    @Test
    fun `片单里没有的名字一律不命中`() {
        assertFalse(index().doubanListed("从没上过榜", "2020"))
        assertFalse(index().doubanListed("《》", "2020"))
    }

    @Test
    fun `简介命中按归一后的片名而不是原样`() {
        assertTrue(index().synopsisListed("《战争风云》"))
        assertFalse(index().synopsisListed("另一个名字"))
    }

    @Test
    fun `两份都没沾上才算缺口`() {
        assertTrue(index().evidenceOf("谁都搜不到", "2020").gap)
        assertFalse(index().evidenceOf("战争风云", "2020").gap)
    }

    @Test
    fun `长题名即使两份证据都有也算缺口`() {
        val long = "一个非常长非常长非常长的题名"
        val i = EvidenceIndex(
            doulistYears = mapOf(EvidenceIndex.normalize(long) to setOf("2020")),
            synopsisKeys = setOf(EvidenceIndex.normalize(long))
        )
        assertTrue(i.evidenceOf(long, "2020").longTitle)
        assertTrue(i.evidenceOf(long, "2020").gap)
    }

    @Test
    fun `归一口径与 app 侧 SynopsisGate 逐字同源`() {
        // 漂了就会出现"电脑按一种键查证据、盒子按另一种键"，两份索引静默错开
        val app = trainerRepoFile("core/spider/src/main/java/com/redtv/tv/core/spider/SynopsisGate.kt").readText()
        val ours = trainerRepoFile(
            "tools/trainer/src/main/kotlin/com/redtv/tv/trainer/ReviewEvidence.kt"
        ).readText()
        val re = Regex("fun normalize\\(s: String\\): String =\\s*(.+)")
        val a = re.find(app)
        val b = re.find(ours)
        assertTrue("SynopsisGate.normalize 换了写法：先同步这份副本再改断言", a != null && b != null)
        assertEquals(a!!.groupValues[1].trim(), b!!.groupValues[1].trim())
    }

    @Test
    fun `读盘时短简介不建键片单跳表头`() {
        val dir = tempAssets()
        File(dir, "douban_doulist_2800791.csv").writeText(
            "name,year\n战争风云,2020\n\"带,逗号的\",1990\n,2020\n", Charsets.UTF_8
        )
        File(dir, "douban_doulist_108592425.csv").writeText("name,year\n第二条,2021\n", Charsets.UTF_8)
        File(dir, "douban_synopsis.tsv").writeText(
            "战争风云\t${"很长很长".repeat(6)}\n短的\t只有几个字\n" +
                "\"带,逗号的\"\t${"很长很长".repeat(6)}\n",
            Charsets.UTF_8
        )
        val i = EvidenceIndex.load(dir)
        assertTrue(i.doubanListed("战争风云", "2020"))
        assertTrue(i.doubanListed("带,逗号的", "1990"))
        assertTrue(i.doubanListed("第二条", "2021"))
        assertFalse("表里点名了空名也不许建键", i.doubanListed("", "2020"))
        assertTrue(i.synopsisListed("战争风云"))
        assertTrue(i.synopsisListed("带,逗号的"))
        assertFalse("短于 20 字的简介不配当证据", i.synopsisListed("短的"))
        // 两份片单各自的片名都算：战争风云 + 带,逗号的 + 第二条
        assertEquals(3, i.doulistTitles())
    }

    @Test
    fun `三份证据资产缺哪一份就点名哪一份`() {
        val all = listOf(
            "douban_doulist_2800791.csv",
            "douban_doulist_108592425.csv",
            "douban_synopsis.tsv"
        )
        for (missing in all) {
            val dir = tempAssets()
            for (name in all.filter { it != missing }) {
                val body = if (name.endsWith(".csv")) "name,year\n甲,2020\n" else "甲\t长长长长长长长长长长长长长长长长长长长长\n"
                File(dir, name).writeText(body, Charsets.UTF_8)
            }
            val e = runCatching { EvidenceIndex.load(dir) }.exceptionOrNull()
            assertTrue("缺 $missing 应该当场拒绝而不是当成零证据", e is IllegalArgumentException)
            assertTrue("报错要点名缺的那一份，实际：${e?.message}", e!!.message!!.contains(missing))
        }
    }

    @Test
    fun `随包的三份证据资产真读得动`() {
        val i = EvidenceIndex.load(File(trainerRepoRoot(), "app/src/main/assets"))
        assertTrue("片单只读到 ${i.doulistTitles()} 个片名，两份 CSV 合计应有上千行", i.doulistTitles() >= 1000)
        assertTrue(i.synopsisListed("我的团长我的团"))
        assertFalse(i.synopsisListed("这部根本没进简介总表"))
    }

    private fun tempAssets(): File =
        File(System.getProperty("java.io.tmpdir"), "redtv-evidence-${System.nanoTime()}").apply { mkdirs() }
}
