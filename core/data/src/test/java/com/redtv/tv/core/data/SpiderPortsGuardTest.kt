package com.redtv.tv.core.data

import android.content.Context
import com.redtv.tv.core.common.FilterModel
import com.redtv.tv.core.common.Mod1Scorer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-C：SpiderPorts 装配的幂等与可诊断守卫。
 *
 * 现状问题：`install` 直接覆盖 4 个字段，无重入保护——重复调用静默覆盖已装实现；
 * 未装配即读则抛裸 `UninitializedPropertyAccessException`，无诊断信息。
 *
 * 加固后不变量：
 * 1. 首次 `install` 成功；重复 `install` 抛带明确语义的 [IllegalStateException]，不静默覆盖。
 * 2. 未装配时读取端口抛可读诊断（`requireInstalled`），而非裸异常。
 * 3. `isInstalled()` 反映装配状态。
 *
 * 说明：`SpiderPorts` 是 object 单例，状态跨测试方法共享。幂等用例用"先探测是否已装"的
 * 写法，保证无论执行顺序如何都能验证幂等行为，不依赖固定顺序。
 */
class SpiderPortsGuardTest {

    private object FakeSynopsis : SynopsisPort {
        override fun listed(context: Context, title: String): Boolean = false
        override fun rawSynopses(context: Context, titles: Collection<String>): Map<String, String> = emptyMap()
        override fun rejectsBlankSynopsis(desc: String?): Boolean = false
        override fun normalize(title: String): String = title
    }

    private object FakeDouban : DoubanListPort {
        override fun listed(context: Context, title: String, year: String?): Boolean = false
    }

    private object FakeFilter : FilterModelPort {
        override fun model(context: Context): FilterModel = FilterModel.EMPTY
        override fun mod1(context: Context): Mod1Scorer? = null
    }

    private object FakeCollector : CollectorPort {
        override suspend fun collectAll(context: Context): CollectReport =
            CollectReport(0, 0, null, false, CollectReportVerdict.ALL_OK, null)
    }

    private fun installOnce() {
        SpiderPorts.install(FakeSynopsis, FakeDouban, FakeFilter, FakeCollector)
    }

    /** 重复 install 必须抛明确异常，不能静默覆盖。 */
    @Test
    fun `重复安装 SpiderPorts 抛出明确异常而非静默覆盖`() {
        // 先探测：若已被其它用例装配，install 直接抛——幂等保护已生效，直接通过。
        try {
            installOnce()
        } catch (e: IllegalStateException) {
            assertTrue("重复安装的异常语义应明确", e.message!!.contains("装配") || e.message!!.contains("重复"))
            return
        }
        // 首次成功后再装一次，必须抛。
        val ex = assertThrows(IllegalStateException::class.java) { installOnce() }
        assertTrue(
            "重复安装应给出可读诊断，实际：${ex.message}",
            ex.message!!.contains("装配") || ex.message!!.contains("重复")
        )
    }

    /** 装配状态可查询：装完 isInstalled 为真。 */
    @Test
    fun `装配后 isInstalled 为真`() {
        // 幂等用例可能已装；无论先后，装一次后状态必须为真。
        try { installOnce() } catch (_: IllegalStateException) { /* 已装 */ }
        assertTrue("install 后 isInstalled 应为 true", SpiderPorts.isInstalled())
    }
}
