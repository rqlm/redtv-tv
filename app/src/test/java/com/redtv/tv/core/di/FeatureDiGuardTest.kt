package com.redtv.tv.core.di

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DI 收口守卫：feature 层的 ViewModel 只能通过构造参数拿依赖。
 *
 * 防回潮：`noticed: AppNoticer = ServiceLocator` 这种默认值写起来最省事，
 * 但会让 VM 在单测里悄悄连上进程级单例，测出来的行为与生产装配脱钩。
 * 判据是符号而非行号：源码增删行不会让守卫变脆。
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

    @Test
    fun `每个 ViewModel 的工厂都接收 AppContainer`() {
        val factoryPattern = Regex("""fun factory\(\s*container: AppContainer""")
        val missing = viewModels
            .filterNot { factoryPattern.containsMatchIn(it.readText(Charsets.UTF_8)) }
            .map { it.name }
        assertEquals("这些 ViewModel 的工厂还没有改走 AppContainer：$missing", emptyList<String>(), missing)
    }

    /**
     * AR-03 的守卫：feature 层不许出现对 core.spider 的编译期引用（import 或全限定名）。
     * 采集侧能力一律走 `core:data` 的端口（PlaybackPort / CollectSchedulePort），
     * 实现与装配分别钉在 core.spider 与 ServiceLocator——否则采集改规格就会牵动播放页。
     *
     * 只认 `com.redtv.tv.core.spider` 这个包前缀形态：注释里光写"core.spider"四个字不算引用。
     */
    @Test
    fun `feature 层不再引用 core spider`() {
        val sources = featureDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()
        assertTrue("一个 feature 源文件都没扫到，守卫失效", sources.isNotEmpty())
        val offenders = sources
            .filter { it.readText(Charsets.UTF_8).contains("com.redtv.tv.core.spider") }
            .map { it.name }
        assertEquals(
            "feature 层出现了 core.spider 的编译期引用（改走 core:data 端口）: $offenders",
            emptyList<String>(),
            offenders
        )
    }
}
