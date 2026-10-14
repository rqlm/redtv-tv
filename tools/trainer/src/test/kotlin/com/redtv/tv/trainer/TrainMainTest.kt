package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `train` 出货前的两道纸面闸门：
 * ① 写出的模型必须能被推理侧**原样读回**（不只是阈值行对得上）；
 * ② 与上一版的差异段必须在校验阶段就成形——这一段里 `FilterModel.parse(previous)` 会抛，
 *    所以它绝不能落在任何一次写盘之后。
 */
class TrainMainTest {

    private val pos = listOf("亮剑", "地道战", "铁道游击队")
    private val neg = listOf("总裁的替身新娘", "总裁在上", "宫斗风云")

    private val meta = mapOf("block_threshold" to "1.01", "model_version" to "1")

    @Test
    fun `闸门放行推理侧读得回来的合格写出`() {
        val features = Learner.grow(pos, neg, LearnParams())
        val model = validateShipped(Learner.render(features, meta), features.size)
        assertEquals(FilterModel.DISABLED_THRESHOLD, model.blockThreshold, 1e-9)
        assertTrue(!model.blockingEnabled)
        assertEquals(features.size, model.weights.size)
    }

    /** 逗号小数点的 Locale 下权重行会被 parse 整片丢掉：闸门必须当场拦住，而不是静默出货空模型 */
    @Test
    fun `闸门拒绝推理侧读不回来的写出`() {
        val commaDecimal = buildString {
            append("block_threshold=1.01\n")
            append(FilterModel.WEIGHTS_MARKER).append('\n')
            append("总裁\t1,6094\t# neg=2 pos=0\n")
            append("宫斗\t1,2041\t# neg=1 pos=0\n")
        }
        assertEquals("样例本身就是读不回来的：0 片", 0, FilterModel.parse(commaDecimal).weights.size)
        assertThrows(IllegalStateException::class.java) { validateShipped(commaDecimal, 2) }
    }

    /** 可达阈值（阶段二被偷偷打开）同样不许过闸门 */
    @Test
    fun `闸门拒绝可达阈值的写出`() {
        val features = Learner.grow(pos, neg, LearnParams())
        val reachable = Learner.render(features, mapOf("block_threshold" to "0.90"))
        assertThrows(IllegalStateException::class.java) { validateShipped(reachable, features.size) }
    }

    @Test
    fun `首版没有上一版可比`() {
        val shipped = FilterModel.parse(Learner.render(Learner.grow(pos, neg, LearnParams()), meta))
        val text = previousDiffSection(null, shipped)
        assertTrue(text, text.contains("首版"))
    }

    /**
     * 这条分支此前从未执行过（每次生成报告时资产都不在盘上）。
     * 用合成的"上一版"走一遍：新增/移除/阈值三段都得印出来，且不抛。
     */
    @Test
    fun `上一版存在时差异行印得出来且不抛`() {
        val shipped = Learner.grow(pos, neg, LearnParams())
        val shippedModel = FilterModel.parse(Learner.render(shipped, meta))
        // 上一版 = 随包版去掉第一个片段、再加进两个今天没有的片段
        val olderFeatures = shipped.drop(1) +
            Feature("旧片段甲", 1.5, 4, 0) + Feature("旧片段乙", 0.8, 2, 1)
        val previous = Learner.render(olderFeatures, meta)

        val text = previousDiffSection(previous, shippedModel)

        assertTrue(text, text.contains("与上一版差异"))
        assertTrue(text, text.contains("新增 1 片"))
        assertTrue(text, text.contains("移除 2 片"))
        assertTrue(text, text.contains("- 新增：${shipped.first().fragment}"))
        assertTrue(text, text.contains("旧片段甲"))
        assertTrue(text, text.contains("旧片段乙"))
        assertTrue(text, text.contains("阈值 1.01 → 1.01"))
        // 旧版 md5 要印得出来（32 位十六进制），否则报告里的差异无从复核
        assertTrue(text, Regex("旧 md5 `[0-9a-f]{32}`").containsMatchIn(text))
    }

    /**
     * 上一版被手改/格式漂移时 `FilterModel.parse(previous)` 会抛。
     * 修好后这一步发生在**任何写盘之前**，所以抛出去仓库仍是干净状态；
     * 这里先把"它会抛、且只经由校验段抛"钉住。
     */
    @Test
    fun `上一版缺权重段时差异段当场抛错`() {
        val shipped = FilterModel.parse(Learner.render(Learner.grow(pos, neg, LearnParams()), meta))
        assertThrows(IllegalArgumentException::class.java) { previousDiffSection("手改过的坏文件", shipped) }
    }

    /** 上一版是空串（刚 `touch` 出来但没内容）也不能让 train 在半写状态下崩 */
    @Test
    fun `上一版是空文件时差异段抛错而不是写出空模型`() {
        val shipped = FilterModel.parse(Learner.render(Learner.grow(pos, neg, LearnParams()), meta))
        assertThrows(IllegalArgumentException::class.java) { previousDiffSection("", shipped) }
    }
}
