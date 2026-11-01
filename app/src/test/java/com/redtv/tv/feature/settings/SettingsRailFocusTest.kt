package com.redtv.tv.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 需求#6（2026-11-01「设置页默认的焦点不是返回按钮」）里唯一能离线判对错的一层：
 * 进设置页后往左列当前分组抢焦点的那套重试节奏。
 *
 * 焦点到底落没落只能靠雷电设备轮的 uiautomator（本模块没有 Robolectric，connectedAndroidTest
 * 又是硬禁止），所以这里钉的是策略本身：抢多少次、每次隔多久、什么时候必须收手。
 * 这三条写在 composable 里就没人能测，改坏了要等装机才发现。
 */
class SettingsRailFocusTest {

    @Test
    fun `焦点已经落到左列就立刻收手`() {
        assertTrue("拿到焦点还继续抢，会在用户往右栏走的时候把焦点拽回来", SettingsRailFocus.shouldStop(true, 0))
    }

    @Test
    fun `没拿到焦点时还要继续抢`() {
        assertFalse(SettingsRailFocus.shouldStop(false, 0))
        assertFalse(SettingsRailFocus.shouldStop(false, SettingsRailFocus.MAX_ATTEMPTS - 1))
    }

    /** 预算必须封顶：读库慢/首帧被外层抢走时，无限重试等于跟用户无限抢焦点 */
    @Test
    fun `抢焦预算用尽后收手`() {
        assertTrue(SettingsRailFocus.shouldStop(false, SettingsRailFocus.MAX_ATTEMPTS))
    }

    @Test
    fun `退避按次数加长`() {
        assertEquals(80L, SettingsRailFocus.backoffMs(0))
        assertEquals(160L, SettingsRailFocus.backoffMs(1))
        assertEquals(80L * SettingsRailFocus.MAX_ATTEMPTS, SettingsRailFocus.backoffMs(SettingsRailFocus.MAX_ATTEMPTS - 1))
    }
}
