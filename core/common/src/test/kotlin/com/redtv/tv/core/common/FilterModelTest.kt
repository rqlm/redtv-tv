package com.redtv.tv.core.common

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.FilterDecision
import com.redtv.tv.core.common.FilterFeatures
import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 模型的对外承诺：能读文件、能打分、能说清"因为哪个词"，并且**出厂状态一定是"不拦"**。
 * 阈值语义只有一条：`block_threshold > 1.0` 是不可达＝关闭（score 永远 ≤1），
 * 阶段二的开关在数据里不在代码里。
 */
class FilterModelTest {

    private val model = FilterModel(
        weights = mapOf("t:总裁" to 1.8342, "t:和离" to 1.7011, "t:特战" to 0.9),
        blockThreshold = FilterModel.DISABLED_THRESHOLD
    )

    @Test
    fun `没有命中特征时 z 为零、分数是中性的零点五`() {
        assertEquals(0.0, model.z(FilterInput("亮剑")), 1e-9)
        assertEquals(0.5, model.score(FilterInput("亮剑")), 1e-9)
        assertFalse(model.blockingEnabled)
    }

    @Test
    fun `命中多个特征时权重求和，分数随之抬高`() {
        assertTrue(model.score(FilterInput("总裁与公主的和离大戏")) > model.score(FilterInput("总裁")))
        assertTrue(model.z(FilterInput("总裁与公主的和离大戏")) > model.z(FilterInput("总裁")))
    }

    @Test
    fun `topReason 给命中特征里权重最高的那一片`() {
        assertEquals("总裁", model.topReason(FilterInput("总裁与和离")))
        assertEquals("特战", model.topReason(FilterInput("特战行动")))
        assertNull(model.topReason(FilterInput("亮剑")))
    }

    @Test
    fun `出厂阈值不可达，谁都拦不住`() {
        assertFalse(model.blocked(FilterInput("总裁与和离")))
        assertEquals(FilterDecision.COLLECT, model.decide(FilterInput("总裁与和离"), blockedSoFar = 0, quotaPerRound = 200))
    }

    @Test
    fun `开了线以后按分数拦，配额用满则照收`() {
        val on = model.copy(blockThreshold = 0.8)
        assertTrue(on.blockingEnabled)
        assertEquals(FilterDecision.BLOCK, on.decide(FilterInput("总裁与和离"), 0, 200))
        assertEquals(FilterDecision.COLLECT, on.decide(FilterInput("亮剑"), 0, 200))
        assertEquals(FilterDecision.OVER_QUOTA_COLLECT, on.decide(FilterInput("总裁与和离"), 200, 200))
    }

    @Test
    fun `空模型等于没装模型：分数中性、永不拦停`() {
        assertEquals(0.5, FilterModel.EMPTY.score(FilterInput("总裁与和离")), 1e-9)
        assertNull(FilterModel.EMPTY.topReason(FilterInput("总裁与和离")))
        assertEquals(FilterDecision.COLLECT, FilterModel.EMPTY.decide(FilterInput("总裁与和离"), 0, 200))
    }

    @Test
    fun `parse 读回头部配置与权重表，容忍行内注释`() {
        val text = buildString {
            append("# redtv filter model\n")
            append("model_version=1\n")
            append("feature_domain=title_ngram\n")
            append("block_threshold=1.01        # 出厂不可达\n")
            append(FilterModel.WEIGHTS_MARKER).append("\n")
            append("总裁\t1.8342\n")
            append("和离\t1.7011\n")
        }
        val m = FilterModel.parse(text)
        assertEquals(1.01, m.blockThreshold, 1e-9)
        assertEquals("title_ngram", m.meta["feature_domain"])
        assertEquals(setOf("t:总裁", "t:和离"), m.weights.keys)
        assertEquals(1.8342, m.weights["t:总裁"]!!, 1e-9)
    }

    @Test
    fun `parse 只给无前缀键补 t 前缀，已带命名空间的键原样保留`() {
        val text = buildString {
            append("block_threshold=1.01\n")
            append(FilterModel.WEIGHTS_MARKER).append("\n")
            append("总裁\t1.0\n")
            append("t:总裁\t1.0\n")
            append("d:谍战\t1.0\n")
        }
        val m = FilterModel.parse(text)
        assertEquals(
            "裸键补 t:、已带 t:/d: 的键原样保留，绝不允许双前缀",
            listOf("t:总裁", "d:谍战"),
            m.weights.keys.toList()
        )
        assertTrue("d: 键必须让模型知道自己有简介通道", m.hasDescChannel)
    }

    @Test
    fun `parse 丢掉非正权重与残缺行，不把坏行变成坏模型`() {
        val text = buildString {
            append("block_threshold=1.01\n")
            append(FilterModel.WEIGHTS_MARKER).append("\n")
            append("抗战\t-0.5\n")
            append("孤行\n")
            append("游击\t2.0\n")
        }
        val m = FilterModel.parse(text)
        assertEquals(setOf("t:游击"), m.weights.keys)
    }

    @Test
    fun `有 d 权重时 简介有效字数达标就走简介通道`() {
        val m = FilterModel(
            weights = mapOf("d:谍战" to 1.0, "t:总裁" to 1.0),
            blockThreshold = FilterModel.DISABLED_THRESHOLD
        )
        val short = m.channelOf(FilterInput("总裁", "谍战"))
        assertEquals("有效字数不足 30 必须退回题名", FilterChannel.TITLE, short)

        val long = m.channelOf(FilterInput("总裁", "谍战".repeat(20)))
        assertEquals("简介够长就走简介", FilterChannel.SYNOPSIS, long)
        // R8：40 字简介会切出 d:战谍 / d:谍战谍 / d:战谍战 … 等 3/4 字片段，不能只断言集合恰好一片
        val evidence = m.evidenceOf(FilterInput("总裁", "谍战".repeat(20)))
        assertTrue("简介通道的证据必须全部来自 d: 命名空间：$evidence", evidence.all { it.startsWith(FilterFeatures.DESC_PREFIX) })
        assertTrue("简介通道必须看到 d:谍战：$evidence", evidence.contains("d:谍战"))
        assertEquals("只有 d:谍战 带权重 1.0", 1.0, m.z(FilterInput("亮剑", "谍战".repeat(20))), 1e-9)
        assertEquals(
            "走简介时题名一分不加：t:总裁 有权重也不许进来",
            m.z(FilterInput("亮剑", "谍战".repeat(20))),
            m.z(FilterInput("总裁", "谍战".repeat(20))),
            1e-9
        )
    }

    @Test
    fun `suspectOf 在简介通道返回 SYNOPSIS 与前缀无关的理由`() {
        val m = FilterModel(
            weights = mapOf("d:谍战" to 1.0, "t:总裁" to 1.0),
            blockThreshold = FilterModel.DISABLED_THRESHOLD
        )
        val long = m.suspectOf(FilterInput("总裁", "谍战".repeat(20)))
        assertEquals(FilterChannel.SYNOPSIS, long.channel)
        assertEquals("谍战", long.reason)
        assertFalse("上屏理由不得带命名空间前缀", long.reason.contains(":"))

        val short = m.suspectOf(FilterInput("总裁", "谍战"))
        assertEquals(FilterChannel.TITLE, short.channel)
        assertEquals("总裁", short.reason)
    }

    @Test
    fun `零权重特征永远不能成为上屏理由`() {
        val zero = FilterModel(
            weights = mapOf("t:总裁" to 0.0),
            blockThreshold = FilterModel.DISABLED_THRESHOLD
        )
        assertNull(zero.topReason(FilterInput("总裁")))
        assertEquals("", zero.suspectOf(FilterInput("总裁")).reason)
    }

    @Test
    fun `缺权重段的文件直接报错，不静默当成空模型`() {
        try {
            FilterModel.parse("model_version=1\n")
            fail("应当抛 IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("权重段"))
        }
    }
}
