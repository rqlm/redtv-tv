package com.redtv.tv.core.di

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P1-C：AppContainer 装配的初始化保护与可测注入缝。
 *
 * 现状问题：RedtvApp.container 是 lateinit，若 ServiceLocator.init 在装配前抛异常，
 * container 不赋值；rememberAppContainer() 直接 as RedtvApp 硬取 .container，
 * 触发裸 UninitializedPropertyAccessException，无诊断、且测试无法注入替身容器。
 *
 * 加固后不变量（源码守卫，同 PlayerRecompositionGuardTest 模式）：
 * 1. 提供 CompositionLocal 注入缝 LocalAppContainer，测试可覆盖。
 * 2. rememberAppContainer 对未装配容器给出可读诊断（走 isContainerInitialized），而非裸强转。
 * 3. RedtvApp 暴露 isContainerInitialized 供诊断查询。
 */
class AppContainerInitGuardTest {

    private val appContainer = File("src/main/java/com/redtv/tv/core/di/AppContainer.kt")
    private val redtvApp = File("src/main/java/com/redtv/tv/RedtvApp.kt")

    @Test
    fun `rememberAppContainer 提供可覆盖的注入缝`() {
        assertTrue("找不到 AppContainer.kt：${appContainer.absolutePath}", appContainer.isFile)
        val text = appContainer.readText()
        assertTrue(
            "AppContainer.kt 缺少 CompositionLocal 注入缝 LocalAppContainer，测试无法注入替身容器",
            text.contains("LocalAppContainer")
        )
    }

    @Test
    fun `rememberAppContainer 对未装配容器给出可读诊断而非裸强转`() {
        assertTrue("找不到 RedtvApp.kt：${redtvApp.absolutePath}", redtvApp.isFile)
        val containerText = appContainer.readText()
        val appText = redtvApp.readText()
        assertTrue(
            "rememberAppContainer 应检查容器是否已装配（isContainerInitialized），而非裸强转取值",
            containerText.contains("isContainerInitialized")
        )
        assertTrue(
            "RedtvApp 应暴露 isContainerInitialized 供 rememberAppContainer 诊断",
            appText.contains("isContainerInitialized")
        )
    }
}