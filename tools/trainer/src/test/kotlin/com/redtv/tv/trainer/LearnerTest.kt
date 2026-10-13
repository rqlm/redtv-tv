package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学习器只有三条承诺：权重公式与 spec 一致、截断口径确定（同输入必同输出）、
 * 写出来的文件能被推理侧的 `FilterModel.parse` 原样读回。
 */
class LearnerTest {

    private val pos = listOf("亮剑", "地道战", "铁道游击队")
    private val neg = listOf("总裁的替身新娘", "总裁在上", "宫斗风云")

    @Test
    fun `权重是 ln 负率比正率 拉普拉斯 alpha 0 点五`() {
        val f = Learner.grow(pos, neg, LearnParams())
        val 总裁 = f.first { it.fragment == "总裁" }
        // 3 条负样本里 2 条含「总裁」、3 条正样本里 0 条：手工套公式核对，不靠实现自证
        val nr = (2 + 0.5) / (3 + 2 * 0.5)
        val pr = (0 + 0.5) / (3 + 2 * 0.5)
        assertEquals(kotlin.math.ln(nr / pr), 总裁.weight, 1e-9)
        assertEquals(2, 总裁.negHits)
        assertEquals(0, 总裁.posHits)
    }

    @Test
    fun `非正权重一律丢掉 红色侧独有的片段不进模型`() {
        val f = Learner.grow(pos, neg, LearnParams())
        assertTrue(f.none { it.fragment == "亮剑" })
        assertTrue(f.all { it.weight > 0.0 })
    }

    @Test
    fun `截断按权重降序 同权重按负命中 再按字典序 可复现`() {
        val p = LearnParams(maxFeatures = 5)
        val a = Learner.grow(pos, neg, p)
        val b = Learner.grow(pos, neg, p)
        assertEquals(5, a.size)
        assertEquals(a.map { it.fragment }, b.map { it.fragment })
        assertEquals(a.sortedWith(
            compareByDescending<Feature> { it.weight }.thenByDescending { it.negHits }.thenBy { it.fragment }
        ).map { it.fragment }, a.map { it.fragment })
    }

    @Test
    fun `留出集每五留一 两侧各自切 不重叠`() {
        val titles = (1..11).map { "片子$it" }
        val s = Learner.splitHoldout(titles, every = 5)
        assertEquals(9, s.train.size)
        assertEquals(listOf("片子5", "片子10"), s.hold)
        assertTrue(s.train.intersect(s.hold.toSet()).isEmpty())
        assertEquals(11, s.train.size + s.hold.size)
    }

    @Test
    fun `render 写出的文件能被推理侧原样读回`() {
        val f = Learner.grow(pos, neg, LearnParams())
        val text = Learner.render(f, mapOf("block_threshold" to "1.01", "model_version" to "1"))
        val m = FilterModel.parse(text)
        assertEquals(1.01, m.blockThreshold, 1e-9)
        assertFalse(m.blockingEnabled)
        assertEquals(f.map { it.fragment }.toSet(), m.weights.keys)
        f.forEach { assertEquals(it.weight, m.weights[it.fragment]!!, 1e-4) }
    }

    @Test
    fun `出厂阈值下曲线不可能杀任何一条`() {
        val model = FilterModel(
            weights = Learner.grow(pos, neg, LearnParams()).associate { it.fragment to it.weight },
            blockThreshold = FilterModel.DISABLED_THRESHOLD
        )
        // 曲线是按阈值参数扫的，与模型自带的 block_threshold 无关
        val points = Learner.curve(model, pos, neg, listOf(0.9, 0.99, FilterModel.DISABLED_THRESHOLD))
        assertEquals(3, points.size)
        assertEquals(0, points.last().killPos)
        assertEquals(0, points.last().catchNeg)
        // 负向对照：阈值压到 0.0，同一份权重立刻开始拦人——证明上面那两个 0 不是空转
        val open = Learner.curve(model, pos, neg, listOf(0.0)).first()
        assertEquals(neg.size, open.catchNeg)
    }

    /**
     * T1 遗留（`deferred-to-T5`）的测量口径：只数 **normTitle 之后**仍留在串里的字母表之外字符。
     * normTitle 自己剥掉的标点（间隔号、书名号）不算泄漏，否则报表会把已经修好的东西再报一遍。
     */
    @Test
    fun `字母表测量只报归一后仍残留的字符`() {
        assertEquals(emptySet<Char>(), Learner.outsideFeatureAlphabet("《长津湖·水门桥》"))
        assertEquals(setOf('；'), Learner.outsideFeatureAlphabet("长津湖；水门桥"))
        // 字母表内的一律不报：汉字、ASCII 数字、大小写字母（小写化后）
        assertEquals(emptySet<Char>(), Learner.outsideFeatureAlphabet("兵变1929 4K"))
    }
}
