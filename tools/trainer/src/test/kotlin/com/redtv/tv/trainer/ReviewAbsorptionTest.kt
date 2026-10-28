package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 吸收门（spec §8）：裁成不留的，重训后模型到底学到没有 */
class ReviewAbsorptionTest {

    private fun row(title: String, verdict: Verdict, year: String? = "2020") =
        VerdictRow(title, year, verdict)

    @Test
    fun `空模型一条都学不到所以全算未吸收`() {
        val r = ReviewAbsorption.gate(FilterModel.EMPTY, listOf(row("战争风云", Verdict.NOTRED)))
        assertEquals(1, r.unabsorbed.size)
        assertFalse(r.passed)
    }

    @Test
    fun `权重里有题名片段就算吸收`() {
        val model = FilterModel(mapOf("t:战争" to 5.0), FilterModel.DISABLED_THRESHOLD)
        val r = ReviewAbsorption.gate(model, listOf(row("战争风云", Verdict.NOTRED)))
        assertTrue(r.passed)
        assertTrue(r.unabsorbed.isEmpty())
    }

    @Test
    fun `满分题名不会被当成学不到`() {
        // sigmoid 取得到恰好 1.0（记忆里的出包门有 2 部打到满分）：门是"<=0.5 才算没学"，
        // 这条钉住它没被写成 ">=0.5"，否则满分那批反而全被当成未吸收
        val model = FilterModel(mapOf("t:总裁" to 99.0), FilterModel.DISABLED_THRESHOLD)
        val r = ReviewAbsorption.gate(model, listOf(row("总裁小甜妻", Verdict.RED_REJECT)))
        assertTrue(r.passed)
        assertTrue(r.unabsorbed.isEmpty())
    }

    @Test
    fun `归一后没片段的题名学不到，单独收口`() {
        val r = ReviewAbsorption.gate(
            FilterModel(mapOf("t:战争" to 5.0), FilterModel.DISABLED_THRESHOLD),
            listOf(row("《》", Verdict.NOTRED))
        )
        assertEquals(1, r.unlearnable.size)
        assertTrue(r.unabsorbed.isEmpty())
        // 学不到不等于没通过：这一类是"模型永远管不了"，只能靠规则
        assertTrue(r.passed)
    }

    @Test
    fun `形态退只进规则不进模型分母`() {
        val r = ReviewAbsorption.gate(
            FilterModel.EMPTY,
            listOf(row("某部电影", Verdict.FORM_REJECT), row("某部非红", Verdict.NOTRED))
        )
        assertEquals(listOf("某部电影"), r.ruleOnly)
        assertEquals(listOf("某部非红"), r.unabsorbed.map { it.first })
    }

    @Test
    fun `keep 与错标不参与吸收门`() {
        val r = ReviewAbsorption.gate(
            FilterModel.EMPTY,
            listOf(row("留下的", Verdict.KEEP), row("错标的", Verdict.WRONG_WORK))
        )
        assertTrue(r.passed)
        assertTrue(r.unabsorbed.isEmpty() && r.unlearnable.isEmpty() && r.ruleOnly.isEmpty())
    }

    @Test
    fun `恰好 0_5 以下算未吸收`() {
        // 空模型的 sigmoid(0)=0.5：这一档是"模型一点没学"，必须算未吸收而不是吸收
        val r = ReviewAbsorption.gate(FilterModel.EMPTY, listOf(row("战争风云", Verdict.NOTRED)))
        assertEquals(0.5, r.unabsorbed.first().second, 1e-9)
    }
}
