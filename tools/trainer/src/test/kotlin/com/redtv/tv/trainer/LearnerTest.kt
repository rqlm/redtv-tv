package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterChannel
import com.redtv.tv.core.spider.FilterInput
import com.redtv.tv.core.spider.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import java.util.Locale

/**
 * 学习器只有三条承诺：权重公式与 spec 一致、截断口径确定（同输入必同输出）、
 * 写出来的文件能被推理侧的 `FilterModel.parse` 原样读回。
 */
class LearnerTest {

    private val pos = listOf("亮剑", "地道战", "铁道游击队").map { FilterInput(it) }
    private val neg = listOf("总裁的替身新娘", "总裁在上", "宫斗风云").map { FilterInput(it) }

    private val savedLocale = Locale.getDefault()

    @After
    fun `还原默认 Locale`() {
        Locale.setDefault(savedLocale)
    }

    /** 渲染口径下的权重：与 `Learner.render` 写进文件的数值同一个 4 位小数、同一个 Locale */
    private fun rendered(weight: Double): String = String.format(Locale.US, "%.4f", weight)

    @Test
    fun `权重是 ln 负率比正率 拉普拉斯 alpha 0 点五`() {
        val f = Learner.grow(pos, neg, LearnParams())
        val 总裁 = f.first { it.fragment == "t:总裁" }
        // 3 条负样本里 2 条含「总裁」、3 条正样本里 0 条：手工套公式核对，不靠实现自证
        val nr = (2 + 0.5) / (3 + 2 * 0.5)
        val pr = (0 + 0.5) / (3 + 2 * 0.5)
        assertEquals(kotlin.math.ln(nr / pr), 总裁.weight, 1e-9)
        assertEquals(2, 总裁.negHits)
        assertEquals(0, 总裁.posHits)
    }

    /**
     * 口径范围只到**两侧条数接近**的教材：3:3 时 `neg=0,pos=1` 的片段权重是 ln(1/3) < 0 被丢掉。
     * 这条性质在 871:196 的真教材上**不成立**，由下面那条不对称用例单独钉住真实行为——
     * 别把这条测试名读成「红色侧独有片段永远不会进模型」。
     */
    @Test
    fun `对称小教材里非正权重一律丢掉`() {
        val f = Learner.grow(pos, neg, LearnParams())
        assertTrue(f.none { it.fragment == "t:亮剑" })
        assertTrue(f.all { it.weight > 0.0 })
    }

    /**
     * 钉住**今天的真实行为**（不是承诺）：α 底数只在 `m < 3n + 2`（α=0.5）时为负。
     * 这里 m=6、n=1 ⇒ 6 ≫ 3·1+2=5，正样本独有片段拿到的是**正**权重，真的进了模型。
     * 关系 m ≫ n 正是随包教材 871:196 的形状（`neg=0,pos=1` → +0.3890，backtest 第 6 节负命中 0 的 99 片）。
     * 这是规格级问题、归用户裁决，实现一行都不改；改公式或改参数让这条断言变红时，就是裁决落地的时候。
     */
    @Test
    fun `不对称教材里正样本独有片段拿到正权重并进模型 钉住今天真实行为`() {
        val asymPos = listOf("亮剑", "地道战", "铁道游击队", "平原游击战", "红旗飘飘", "谷魂")
            .map { FilterInput(it) }
        val asymNeg = listOf("总裁的替身新娘").map { FilterInput(it) }
        val f = Learner.grow(asymPos, asymNeg, LearnParams())

        val 亮剑 = f.firstOrNull { it.fragment == "t:亮剑" }
        assertNotNull("neg=0 而 pos=1 的片段今天会带着正权重进模型", 亮剑)
        assertEquals(0, 亮剑!!.negHits)
        assertEquals(1, 亮剑.posHits)
        // 手工套公式：negRate=(0+0.5)/(1+1)，posRate=(1+0.5)/(6+1)——不是自证，是独立算一遍
        assertEquals(kotlin.math.ln(0.5 / 2.0 / (1.5 / 7.0)), 亮剑.weight, 1e-9)
        assertTrue("正样本独有片段今天拿的是加分而不是负底", 亮剑.weight > 0.0)

        // 同一份教材里 pos≥2 才回到负底：游击 出现在 2 条正样本、0 条负样本 → ln(0.7) < 0 → 被丢
        assertTrue(f.none { it.fragment == "t:游击" })
    }

    /**
     * 数学上相等的权重（`(neg+α)/(pos+α)` 同为 1/3 的一族：`(0,1)`、`(1,4)`）在 double 上差 1 ULP，
     * 老口径让这点尾数决定截断段里谁活下来；现口径把排序主键量化到与渲染同一个 4 位小数，
     * 同权必须严格相等，再由负命中降序决定——换 JDK、换 libm 也不再洗牌。
     */
    @Test
    fun `同权重的片段按负命中降序排 不被浮点尾数洗牌`() {
        val asymPos = listOf(
            "铁道游击队", "红一师特战", "红二师特战", "红三师特战", "红四师特战",
            "东海尖兵", "南岭暗哨", "北斗星辰", "西漠驼铃", "长江防线"
        ).map { FilterInput(it) }
        val asymNeg = listOf("总裁特战新娘", "宫斗风云").map { FilterInput(it) }
        val f = Learner.grow(asymPos, asymNeg, LearnParams())

        val 游击 = f.first { it.fragment == "t:游击" }   // neg=0 pos=1
        val 特战 = f.first { it.fragment == "t:特战" }   // neg=1 pos=4
        assertEquals("两片渲染出来的权重必须同值", rendered(游击.weight), rendered(特战.weight))
        assertTrue(游击.weight > 0.0 && 特战.weight > 0.0)
        // 本机 Temurin 17 上这两片相差 1 ULP（0.2006707…54 vs …37），尾数在前会把 游击 排到前面；
        // 若某个 libm 把它们算成严格相等，老口径也会退到负命中，次序断言在两种 JVM 下都必须成立。
        // 同权 → 负命中多者在前：特战(1) 必须排在 游击(0) 之前
        assertTrue(
            "截断段内的次序由负命中决定，不是由 double 尾数决定（特战 idx=${f.indexOf(特战)}, 游击 idx=${f.indexOf(游击)}）",
            f.indexOf(特战) < f.indexOf(游击)
        )
    }

    @Test
    fun `截断按权重降序 同权重按负命中 再按字典序 可复现`() {
        val p = LearnParams(maxFeatures = 5)
        val a = Learner.grow(pos, neg, p)
        val b = Learner.grow(pos, neg, p)
        assertEquals(5, a.size)
        assertEquals(a.map { it.fragment }, b.map { it.fragment })
        // 排序口径按**渲染后的权重**比，不是按 double 原值比（与同权重那条用例同一把尺）
        val ordered = a.sortedWith(
            compareByDescending<Feature> { rendered(it.weight) }
                .thenByDescending { it.negHits }.thenBy { it.fragment }
        )
        assertEquals(ordered.map { it.fragment }, a.map { it.fragment })
    }

    @Test
    fun `留出集每五留一 两侧各自切 不重叠`() {
        val titles = (1..11).map { FilterInput("片子$it") }
        val s = Learner.splitHoldout(titles, every = 5)
        assertEquals(9, s.train.size)
        assertEquals(listOf("片子5", "片子10"), s.hold.map { it.title })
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

    /**
     * 逗号小数点的 JVM 上，`String.format` 跟默认 Locale 就会把权重写成 `1,6094`：
     * `FilterModel.parse` 的 `toDoubleOrNull()` 认不出来，整片静默消失，而旧的闸门只看
     * `block_threshold`，照样把**空模型**当合格品出货。render 的格式必须钉死 Locale。
     */
    @Test
    fun `render 的小数分隔符不跟随 JVM 默认 Locale`() {
        val f = Learner.grow(pos, neg, LearnParams())
        Locale.setDefault(Locale.forLanguageTag("de-DE"))   // 1,6094 这种写法
        val text = Learner.render(f, mapOf("block_threshold" to "1.01", "model_version" to "1"))
        val m = FilterModel.parse(text)
        assertEquals("逗号 Locale 下权重整行被 parse 丢掉＝静默出货空模型", f.size, m.weights.size)
        f.forEach { assertEquals(it.weight, m.weights[it.fragment]!!, 1e-4) }
    }

    /** 以 `#` 开头、含制表/换行或为空的片段会被 `FilterModel.parse` 静默丢行或截 key——render 当场拒绝 */
    @Test
    fun `render 拒绝解析不安全的片段`() {
        listOf("#尾巴", "含\t制表", "含\n换行", "").forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) {
                Learner.render(listOf(Feature(bad, 1.0, 3, 0)), emptyMap())
            }
        }
        val ok = listOf(Feature("游击", 1.0, 3, 0), Feature("特战", 1.2, 4, 1))
        assertEquals(2, FilterModel.parse(Learner.render(ok, emptyMap())).weights.size)
    }

    @Test
    fun `出厂阈值下曲线不可能杀任何一条`() {
        val model = FilterModel(
            weights = Learner.grow(pos, neg, LearnParams()).associate { it.fragment to it.weight },
            blockThreshold = FilterModel.DISABLED_THRESHOLD
        )
        // 曲线是按阈值参数扫的，与模型自带的 block_threshold 无关。
        // 注意：1.01 那一档的两个 0 是 `curve` 的 `th <= 1.0` 口径**本身**给的，不是模型表现；
        // 真正的「出厂不可达＝不拦任何人」由推理侧 `FilterModel.blockingEnabled` 保证，所以下面再走一遍推理路径钉它。
        val points = Learner.curve(model, pos, neg, listOf(0.9, 0.99, FilterModel.DISABLED_THRESHOLD))
        assertEquals(3, points.size)
        assertEquals(0, points.last().killPos)
        assertEquals(0, points.last().catchNeg)
        val disabled = model.copy(blockThreshold = FilterModel.DISABLED_THRESHOLD)
        assertTrue((pos + neg).none { disabled.blocked(it) })
        // 负向对照：阈值压到 0.0，同一份权重立刻开始拦人——证明上面那两个 0 不是空转
        val open = Learner.curve(model, pos, neg, listOf(0.0)).first()
        assertEquals(neg.size, open.catchNeg)
    }

    /** 回测第 2 节与第 3/4 节必须走同一条代码路径：curve 的计数与推理侧 blocked() 逐档一致 */
    @Test
    fun `curve 与 blocked 在同一批阈值上给出同一份计数`() {
        val model = FilterModel(
            weights = Learner.grow(pos, neg, LearnParams()).associate { it.fragment to it.weight },
            blockThreshold = FilterModel.DISABLED_THRESHOLD
        )
        val thresholds = (50..99).map { it / 100.0 }
        val points = Learner.curve(model, pos, neg, thresholds)
        thresholds.forEachIndexed { i, th ->
            val m = model.copy(blockThreshold = th)
            assertEquals("阈值 $th 误杀数不一致", pos.count { m.blocked(it) }, points[i].killPos)
            assertEquals("阈值 $th 拦下数不一致", neg.count { m.blocked(it) }, points[i].catchNeg)
        }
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

    @Test
    fun `d 通道用简介片段训练，t 通道用题名片段训练`() {
        val pos = listOf(
            FilterInput("亮剑", "平原作战纪实"),
            FilterInput("地道战", "平原作战纪实"),
            FilterInput("铁道游击队", "平原作战纪实"),
            FilterInput("平原游击战", "平原作战纪实"),
            FilterInput("红旗飘飘", "平原作战纪实"),
            FilterInput("谷魂", "红军长征谍战上海"),
        )
        val neg = listOf(FilterInput("总裁的替身新娘", "都市甜宠爱情故事"))
        val t = Learner.grow(pos, neg, LearnParams(), channel = FilterChannel.TITLE)
        val d = Learner.grow(pos, neg, LearnParams(), channel = FilterChannel.SYNOPSIS)
        assertTrue("题名通道一片都没长出来，前缀断言会空转", t.isNotEmpty())
        assertTrue("简介通道一片都没长出来，前缀断言会空转", d.isNotEmpty())
        assertTrue("题名通道的片段带 t:", t.all { it.fragment.startsWith("t:") })
        assertTrue("简介通道的片段带 d:", d.all { it.fragment.startsWith("d:") })
        assertTrue("简介里的谍战要成为 d 片段", d.any { it.fragment == "d:谍战" })
        assertTrue("题名通道不许出现简介片段", t.none { it.fragment == "d:谍战" })
    }

    @Test
    fun `简介通道拒绝没有简介的输入`() {
        val e = assertThrows(IllegalArgumentException::class.java) {
            Learner.grow(listOf(FilterInput("长征")), emptyList(), LearnParams(), channel = FilterChannel.SYNOPSIS)
        }
        assertTrue(e.message!!.contains("长征"))
    }
}
