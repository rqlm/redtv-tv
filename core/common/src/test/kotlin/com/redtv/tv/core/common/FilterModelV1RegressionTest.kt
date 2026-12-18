package com.redtv.tv.core.common

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 旧模型（v1，无 `d:` 权重）在双通道推理侧的回归夹具。
 *
 * 口径：解析必须把无前缀键映射成 `t:`；分数与 Task 1 落盘的十行固定值**逐位相同**；
 * 没有 `d:` 权重时简介再长也不许改变分数（否则老包升级后拦停行为会静默漂移）。
 */
class FilterModelV1RegressionTest {

    private fun res(name: String): File =
        listOf(File("src/test/resources/$name"), File("../src/test/resources/$name")).first { it.isFile }

    @Test
    fun `旧模型解析后全部映射到题名通道，分数逐位不变`() {
        val m = FilterModel.parse(res("filter_model_v1.txt").readText(Charsets.UTF_8))
        assertFalse("旧模型没有 d: 权重", m.hasDescChannel)
        assertTrue("旧模型的无前缀键必须被映射成 t:", m.weights.keys.all { it.startsWith("t:") })
        // Task 1 审查发现：前缀映射若静默丢键或重复覆盖，下面两条断言看不见；先钉住条目数
        assertEquals("v1 夹具必须完整反序列化成 1500 条权重", 1500, m.weights.size)

        val golden = res("filter_model_v1_scores.tsv").readLines(Charsets.UTF_8)
            .drop(1).filter { it.isNotBlank() }
            .map { it.split('\t') }
        assertEquals(10, golden.size)
        for ((title, expected) in golden) {
            val got = String.format(Locale.US, "%.6f", m.score(FilterInput(title)))
            assertEquals("《$title》在旧模型上的分数变了", expected, got)
            // 没有 d: 权重时，简介再多也不改变分数
            val withDesc = m.score(FilterInput(title, "红军长征谍战上海的风云岁月，抗日根据地的故事"))
            assertEquals("无 d 权重时简介不许影响分数", expected, String.format(Locale.US, "%.6f", withDesc))
        }
    }

    @Test
    fun `空模型的 suspectOf 是 UNSCORED 且走题名通道`() {
        val s = FilterModel.EMPTY.suspectOf(FilterInput("总裁", "红军"))
        assertEquals(FilterModel.UNSCORED, s.score, 0.0)
        assertEquals(FilterChannel.TITLE, s.channel)
        assertEquals("", s.reason)
    }
}
