package com.redtv.tv.feature.home

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P1-B：首页 HomeContent 的参数收敛守卫。
 *
 * 现状问题：HomeContent 有 21 个参数（数据/列表滚动/事件/焦点装置混在一起），易错配、
 * lambda 难稳定，且调用点要逐个传参。收敛为单个 HomeContentScope 数据类后，调用点与
 * 签名都更清晰，也便于后续按分区拆分。
 *
 * 不变量（源码守卫，同 PlayerRecompositionGuardTest 模式）：
 * 1. HomeSections.kt 定义 HomeContentScope 数据类。
 * 2. HomeContent 的签名只收一个 scope: HomeContentScope 参数，不再是 21 个散参。
 */
class HomeContentScopeGuardTest {

    private val homeSections = File("src/main/java/com/redtv/tv/feature/home/HomeSections.kt")

    @Test
    fun `HomeSections 定义了 HomeContentScope 数据类`() {
        assertTrue("找不到 HomeSections.kt：${homeSections.absolutePath}", homeSections.isFile)
        val text = homeSections.readText()
        assertTrue(
            "HomeSections.kt 缺少 HomeContentScope 数据类，HomeContent 的参数没有收敛落点",
            text.contains("data class HomeContentScope")
        )
    }

    @Test
    fun `HomeContent 只收一个 HomeContentScope 参数`() {
        assertTrue("找不到 HomeSections.kt：${homeSections.absolutePath}", homeSections.isFile)
        val text = homeSections.readText()
        val converged = Regex("""fun HomeContent\(\s*scope: HomeContentScope\s*,?\s*\)""")
        assertTrue(
            "HomeContent 未收敛为单一 scope 参数，当前仍是 21 个散参（应形如 fun HomeContent(scope: HomeContentScope)）",
            converged.containsMatchIn(text)
        )
    }
}