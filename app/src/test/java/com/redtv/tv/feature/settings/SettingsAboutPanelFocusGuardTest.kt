package com.redtv.tv.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 需求#8（2026-11-01）：「关于栏内展示的内容 是纯看的焦点不然也不让进去」。
 *
 * 关于那一屏原来给说明文字整块挂了个焦点落点（`SettingGroup(focusable = true)`），
 * 理由是"这块没有可点行，不给落点就滚不动"。用户的裁定是不给进——纯看的就不该抢焦点。
 *
 * 为什么是源码守卫：这里钉的是"焦点落点有没有挂回去"，本模块没有 Robolectric / ui-test，
 * connectedAndroidTest 又硬禁止（护片库）；实际"焦点进不进得去"由雷电设备轮读 focused 节点。
 */
class SettingsAboutPanelFocusGuardTest {

    private val source by lazy {
        listOf("src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 SettingsScreen.kt，守卫失效")
    }

    /** 只截 AboutPanel 那一坨：从函数头到第一个顶格右花括号 */
    private fun aboutBody(): String {
        val start = source.indexOf("private fun AboutPanel(")
        assertTrue("关于面板没了，守卫失效", start >= 0)
        val end = source.indexOf("\n}\n", start)
        assertTrue("关于面板的收尾括号找不到，守卫失效", end > start)
        return source.substring(start, end)
    }

    @Test
    fun `说明块不再整块抢焦点`() {
        val body = aboutBody()
        assertFalse("关于栏的说明文字又挂上了焦点落点：用户裁定纯看的内容不许焦点进去",
            body.contains("focusable = true"))
    }

    @Test
    fun `关于栏里没有任何可点落点`() {
        val body = aboutBody()
        assertFalse("关于栏出现了可点行：焦点能进去就不算纯看",
            body.contains("onClick"))
        assertFalse("关于栏出现了动作行：焦点能进去就不算纯看",
            body.contains("SettingActionRow"))
    }

    @Test
    fun `撤焦点落点不影响说明文字上屏`() {
        val body = aboutBody()
        assertTrue("关于栏的应用说明文字被一起删掉了：撤的是焦点不是内容",
            body.contains("一款放在家里的红色影视电视应用"))
        assertTrue("关于栏的遥控器操作说明被一起删掉了：撤的是焦点不是内容",
            body.contains("遥控器操作：方向键移动焦点"))
        assertTrue("关于栏的名称与版本行被一起删掉了：撤的是焦点不是内容",
            body.contains("应用名称"))
    }
}
