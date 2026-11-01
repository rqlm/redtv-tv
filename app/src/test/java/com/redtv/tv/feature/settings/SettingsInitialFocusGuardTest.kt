package com.redtv.tv.feature.settings

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 需求#6（2026-11-01「设置页默认的焦点不是返回按钮」）的接线守卫。
 *
 * 焦点真正落在哪一格只能靠雷电设备轮的 uiautomator 读 `focused="true"`（本模块没有
 * Robolectric，connectedAndroidTest 又是硬禁止），这里钉的是"接线还在且接对了对象"：
 * 抢焦协程请求的必须是左列当前分组那一格，收手判据必须读左列自己的聚焦观测。
 * 有人把这两条摘掉时先红，不用等设备轮才发现又退回"首帧停在返回按钮"。
 */
class SettingsInitialFocusGuardTest {

    private val source: String = listOf(
        "src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt",
        "app/src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt"
    ).map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
        ?: error("找不到 SettingsScreen.kt，守卫失效")

    @Test
    fun `进页首帧抢的是左列当前分组那一格`() {
        val idx = source.indexOf("SettingsRailFocus.backoffMs(")
        assertTrue("没有进页抢焦协程：焦点仍停在页头那颗返回，按确定会直接退出设置页", idx >= 0)
        val window = source.substring(idx, minOf(idx + 300, source.length))
        assertTrue("抢焦对象不是左列当前分组那一格", window.contains("railFocusers.getValue(selected).requestFocus()"))
    }

    @Test
    fun `抢焦协程的收手判据读的是左列聚焦观测`() {
        assertTrue(
            "收手判据没读左列的聚焦观测：焦点已经落到别处还在一路抢，等于跟用户抢遥控器",
            Regex("""shouldStop\(\s*railHasFocus""").containsMatchIn(source)
        )
        assertTrue(
            "左列那一格没把聚焦回报给抢焦协程：railHasFocus 永远为 false，重试会一路跑满预算",
            Regex("""onFocus\s*=\s*\{[^}]*railHasFocus\s*=\s*true""").containsMatchIn(source)
        )
    }
}
