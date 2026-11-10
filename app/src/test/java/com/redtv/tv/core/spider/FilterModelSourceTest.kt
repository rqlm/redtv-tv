package com.redtv.tv.core.spider

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import com.redtv.tv.core.common.FilterModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 读取口的日志诚实度：`Log.i("过滤模型就位")` 只能真的用在「模型长出来了」的时候。
 *
 * 为什么这条值得单独钉：权重段是空的（`parse` 会静默丢光所有非正权重，`FilterModelShippedTest`
 * 也证明过这是可达状态）时，模型一条也不会拦、`suspectOf` 恒为 UNSCORED，复查页跟没装一模一样。
 * 那时还在 info 级喊"就位：特征 0 条"，日志就是在骗人——将来查"为什么没拦"的人会信了它，
 * 然后去别处找原因。所以空模型必须走 warn，并且把"它什么都不做"说出来。
 *
 * 只测 [FilterModelSource.load]，不碰 `cached`：cache 是 `@Volatile` 私有字段，逐条读它的状态
 * 需要测试后门，而"读一次常驻内存"这件事本身不属于本门的断言。
 */
class FilterModelSourceTest {

    private companion object {
        const val INFO = 1
        const val WARN = 2
        const val ERROR = 3
    }

    /** 每条实际发生的日志：级别 + 正文。桩只记账，断言全在这份台账上做 */
    private val logged = mutableListOf<Pair<Int, String>>()

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } answers { record(INFO, secondArg()) }
        every { Log.w(any(), any<String>()) } answers { record(WARN, secondArg()) }
        every { Log.e(any(), any<String>(), any()) } answers { record(ERROR, secondArg()) }
    }

    @After
    fun tearDown() {
        unmockkAll()
        logged.clear()
    }

    private fun record(level: Int, msg: String): Int {
        logged += level to msg
        return 0
    }

    private fun contextReading(text: String): Context {
        val assets = mockk<AssetManager>()
        every { assets.open(FilterModel.ASSET) } returns ByteArrayInputStream(text.toByteArray())
        val context = mockk<Context>()
        every { context.assets } returns assets
        return context
    }

    private fun contextThatFails(): Context {
        val assets = mockk<AssetManager>()
        every { assets.open(FilterModel.ASSET) } throws FileNotFoundException(FilterModel.ASSET)
        val context = mockk<Context>()
        every { context.assets } returns assets
        return context
    }

    /** 有 meta、有权重段、段里有 1 条正权重 */
    private fun shippedShape(): String =
        "block_threshold = 1.01\n" + FilterModel.WEIGHTS_MARKER + "\n总裁\t2.5\n"

    /** 权重段在，但一条活下来的权重都没有——合法文件，空模型 */
    private fun emptyWeights(): String =
        "block_threshold = 1.01\n" + FilterModel.WEIGHTS_MARKER + "\n"

    @Test
    fun `空权重模型不许报成就位，要 warn 说清它什么都不做`() {
        val model = FilterModelSource.load(contextReading(emptyWeights()))
        assertTrue("空权重段必须解析成空模型", model.weights.isEmpty())

        assertTrue("空模型一条也没长出来，不许出现 info 级「就位」：$logged",
            logged.none { (level, msg) -> level == INFO && msg.contains("就位") })
        assertEquals("空模型要留下一条 warn，不多不少：$logged", 1, logged.count { it.first == WARN })
        val warn = logged.first { it.first == WARN }
        assertTrue("warn 正文要说清权重是空的（将来查日志的人得看懂为什么没拦）：${warn.second}",
            warn.second.contains("空"))
    }

    @Test
    fun `有权重时才报成就位，级别与条数都要对上`() {
        val model = FilterModelSource.load(contextReading(shippedShape()))
        assertEquals("特征条数", 1, model.weights.size)

        assertEquals("就位日志只有一条 info：$logged", 1, logged.count { it.first == INFO })
        assertEquals("有权重时不许报警：$logged", 0, logged.count { it.first == WARN })
        val info = logged.first { it.first == INFO }
        assertTrue("info 要说「就位」并带上特征条数：${info.second}",
            info.second.contains("就位") && info.second.contains("1 条"))
    }

    /**
     * 双通道模型必须**分通道报数**，并把「简介通道开不开」说出口。
     *
     * 只报总数的那句日志在 v2 模型上是会骗人的：`t:` 与 `d:` 各有各的预算，出问题时
     * 「d 通道一片没长出来」和「d 长满了但 t 被挤掉」在日志里长得一模一样。
     * 而旧模型（只有 `t:`）装上 v2 推理侧之后走的是题名兜底，那句必须写明，
     * 否则查日志的人会以为盒子在看简介。
     */
    @Test
    fun `就位日志分通道报数，并说清简介通道开不开`() {
        FilterModelSource.load(contextReading("block_threshold = 1.01\n" + FilterModel.WEIGHTS_MARKER +
            "\nt:总裁\t2.5\nd:谍战\t1.8\n"))
        val dual = logged.first { it.first == INFO }
        assertTrue("要按命名空间分开计数（t:1 / d:1）：${dual.second}",
            dual.second.contains("t:1") && dual.second.contains("d:1"))
        assertTrue("双通道模型要写明简介通道开：${dual.second}", dual.second.contains("简介通道 开"))

        logged.clear()
        FilterModelSource.load(contextReading(shippedShape()))
        val legacy = logged.first { it.first == INFO }
        assertTrue("旧模型（只有 t:）要写明简介通道关、全走题名：${legacy.second}",
            legacy.second.contains("简介通道 关") && legacy.second.contains("题名"))
        assertTrue("旧模型（只有 t:）的 d 计数要如实报 0：${legacy.second}",
            legacy.second.contains("t:1") && legacy.second.contains("d:0"))
    }

    @Test
    fun `读不到 asset 仍按未安装处理，走 error 不走 info`() {
        val model = FilterModelSource.load(contextThatFails())
        assertEquals("读失败兜底成空模型", FilterModel.EMPTY, model)

        assertEquals("读失败只报一条 error：$logged", 1, logged.count { it.first == ERROR })
        assertEquals("读失败不许伪装成就位：$logged", 0, logged.count { it.first == INFO })
        assertEquals("读失败不该出 warn：$logged", 0, logged.count { it.first == WARN })
    }
}
