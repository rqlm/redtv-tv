package com.redtv.tv.feature.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 需求#7 的接线守卫：已看完栏里按【左】，先落到左边那张卡，落不到才交回左列那一格。
 *
 * 为什么是源码守卫而不是 Compose UI 测试：本模块没有 Robolectric / ui-test 依赖，
 * connectedAndroidTest 又是硬禁止（护片库）。卡片实际跳到哪一张由雷电设备轮
 * uiautomator dump 的 focused 节点取证；这里钉的是"接线还在"——
 * 有人把每张卡的焦点自报摘掉、或把右栏那颗一律交回左列的截胡改回去时先红。
 */
class FinishedRowLeftNavGuardTest {

    private val source by lazy {
        listOf("src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 SettingsScreen.kt，守卫失效")
    }

    /** 右栏的【左】先问"左邻是哪一张"，接管对象是栏内卡片，不是左列 */
    @Test
    fun `右栏左键先按位次找左邻那张卡`() {
        val idx = source.indexOf("FinishedRowLeftNav.leftTarget(")
        assertTrue("右栏没有按位次找左邻：焦点在卡上按【左】仍会直接跳到左列「已看完」", idx >= 0)
        val window = source.substring(idx, minOf(idx + 500, source.length))
        assertTrue("算位次读的是各卡自报的焦点地图", window.contains("FinishedRowLeftNav.focusedIndex("))
        assertTrue("接管对象不是栏内卡片", window.contains("finishedFocusers"))
        assertTrue("抢焦走的是 requestFocus", window.contains("requestFocus()"))
    }

    /** 算不出左邻（最左那张 / 焦点不在卡上）时必须仍交回左列那一格——BUG-1 的出口不能被摘掉 */
    @Test
    fun `没有左邻时仍交回左列当前那一格`() {
        val idx = source.indexOf("FinishedRowLeftNav.leftTarget(")
        assertTrue("右栏没有按位次找左邻，兜底路径也无处可查", idx >= 0)
        val window = source.substring(idx, minOf(idx + 500, source.length))
        assertTrue("左列兜底出口没了：焦点在同组按钮上时按【左】会没人接管",
            window.contains("railFocusers.getValue(selected)"))
    }

    /** 每张卡必须自报焦点，否则位次永远是 -1，本次改动等于没接 */
    @Test
    fun `栏内每张卡自报焦点并挂上抢焦位`() {
        assertTrue("卡片没有把焦点回报给栏外：右栏算不出焦点位次，按【左】还是直接跳左列",
            Regex("""onFocusChanged\s*\{\s*cardFocused\[""").containsMatchIn(source))
        assertTrue("卡片没挂 FocusRequester：算出左邻也抢不到焦点",
            source.contains("focusRequester(cardFocusers"))
    }
}
