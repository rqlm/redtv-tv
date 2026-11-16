package com.redtv.tv.core.di

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DI 收口守卫：feature 层只能通过构造参数拿依赖。
 *
 * 防回潮：noticed: AppNoticer = ServiceLocator 这种默认值写起来最省事，
 * 但会让 VM 在单测里悄悄连上进程级单例，测出来的行为与生产装配脱钩。
 * 判据是符号而非行号：源码增删行不会让守卫变脆。
 *
 * P1-D 扩围：ServiceLocator 的扫描从「仅 *ViewModel.kt」扩到「整个 feature 目录的所有源文件」，
 * 堵住非 VM 文件（Screen 等）引用全局单例的绕行路径；只认代码引用，注释里提到不算。
 */
class FeatureDiGuardTest {

    private val featureDir: File = listOf(
        File("src/main/java/com/redtv/tv/feature"),
        File("app/src/main/java/com/redtv/tv/feature")
    ).firstOrNull { it.isDirectory }
        ?: error("找不到 feature 源码目录，测试须从模块根或仓库根跑")

    private val viewModels: List<File> = featureDir.walkTopDown()
        .filter { it.isFile && it.name.endsWith("ViewModel.kt") }
        .sortedBy { it.path }
        .toList()

    private val allSources: List<File> = featureDir.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .sortedBy { it.path }
        .toList()

    @Test
    fun `feature 层 ViewModel 不再直接引用 ServiceLocator`() {
        assertTrue("一个 ViewModel 都没扫到，守卫失效", viewModels.isNotEmpty())
        val leaks = viewModels.filter { it.readText(Charsets.UTF_8).contains("ServiceLocator") }
        assertEquals(
            "这些 ViewModel 还在直接引用 ServiceLocator：${leaks.map { it.name }}",
            emptyList<File>(),
            leaks
        )
    }

    /** P1-D：扫描扩到整个 feature 目录，非 ViewModel 文件也不许在代码里引用 ServiceLocator。 */
    @Test
    fun `feature 层所有源文件的代码里都不得引用 ServiceLocator`() {
        assertTrue("一个 feature 源文件都没扫到，守卫失效", allSources.isNotEmpty())
        val offenders = allSources
            .filter { codeReferences(it.readText(Charsets.UTF_8), "ServiceLocator").isNotEmpty() }
            .map { it.name }
        assertEquals(
            "feature 层非 ViewModel 文件在代码里引用了 ServiceLocator（应改走构造参数/AppContainer）: $offenders",
            emptyList<String>(),
            offenders
        )
    }

    @Test
    fun `每个 ViewModel 的工厂都接收 AppContainer`() {
        val factoryPattern = Regex("""fun factory\(\s*container: AppContainer""")
        val missing = viewModels
            .filterNot { factoryPattern.containsMatchIn(it.readText(Charsets.UTF_8)) }
            .map { it.name }
        assertEquals("这些 ViewModel 的工厂还没有改走 AppContainer：$missing", emptyList<String>(), missing)
    }

    /**
     * P1-D：工厂签名合规不等于 initializer 真用 container。断言工厂函数体（initializer 之后）
     * 的代码里不含 ServiceLocator，堵住「留一个合规的死 factory、实际构造仍走全局」的绕行。
     */
    @Test
    fun `ViewModel 工厂函数体内不得引用 ServiceLocator`() {
        val offenders = viewModels.filter { vm ->
            val text = vm.readText(Charsets.UTF_8)
            val idx = text.indexOf("fun factory(")
            if (idx < 0) return@filter false
            val body = text.substring(idx)
            codeReferences(body, "ServiceLocator").isNotEmpty()
        }.map { it.name }
        assertEquals(
            "这些 ViewModel 的工厂函数体里引用了 ServiceLocator（应只用 container 构造）：$offenders",
            emptyList<String>(),
            offenders
        )
    }

    /**
     * AR-03 的守卫：feature 层不许出现对 core.spider 的编译期引用（import 或全限定名）。
     * 采集侧能力一律走 core:data 的端口（PlaybackPort / CollectSchedulePort），
     * 实现与装配分别钉在 core.spider 与 ServiceLocator——否则采集改规格就会牵动播放页。
     *
     * 只认 com.redtv.tv.core.spider 这个包前缀形态：注释里光写 core.spider 四个字不算引用。
     */
    @Test
    fun `feature 层不再引用 core spider`() {
        assertTrue("一个 feature 源文件都没扫到，守卫失效", allSources.isNotEmpty())
        val offenders = allSources
            .filter { it.readText(Charsets.UTF_8).contains("com.redtv.tv.core.spider") }
            .map { it.name }
        assertEquals(
            "feature 层出现了 core.spider 的编译期引用（改走 core:data 端口）: $offenders",
            emptyList<String>(),
            offenders
        )
    }

    /** 检测器自检：能识别代码引用、放过纯注释（否则守卫形同虚设）。 */
    @Test
    fun `代码引用检测器能识别引用并放过注释`() {
        val codeOnly = "val x = ServiceLocator.repository"
        val commentOnly = "// 这里提到 ServiceLocator.init 不重跑"
        assertTrue("检测器应识别代码引用", codeReferences(codeOnly, "ServiceLocator").isNotEmpty())
        assertTrue("检测器应放过纯注释", codeReferences(commentOnly, "ServiceLocator").isEmpty())
    }

    /** 去掉块注释与行注释，只保留代码，用于判断某符号是否在代码里被引用。 */
    private fun codeReferences(text: String, symbol: String): List<String> {
        val code = stripComments(text)
        return if (code.contains(symbol)) listOf(symbol) else emptyList()
    }

    private fun stripComments(text: String): String {
        val sb = StringBuilder()
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i].code
            if (c == 47 && i + 1 < n && text[i + 1].code == 42) {
                i += 2
                while (i < n && !(text[i].code == 42 && i + 1 < n && text[i + 1].code == 47)) i++
                i += 2
            } else if (c == 47 && i + 1 < n && text[i + 1].code == 47) {
                while (i < n && text[i].code != 10) i++
            } else {
                sb.append(text[i])
                i++
            }
        }
        return sb.toString()
    }
}