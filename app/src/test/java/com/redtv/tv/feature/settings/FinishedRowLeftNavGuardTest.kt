package com.redtv.tv.feature.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 需求#7 的接线守卫：已看完栏里按【左】，先落到左边那张卡，落不到才交回左列那一格。
 *
 * 为什么是源码守卫而不是 Compose UI 测试：本模块没有 Robolectric / ui-test 依赖，
 * connectedAndroidTest 又是硬禁止（护片库）。卡片实际跳到哪一张由雷电设备轮
 * uiautomator dump 的 focused 节点取证；这里钉的是"接线还在"——
 * 有人把每张卡的 `focusProperties { left = … }` 摘掉、或把右栏那颗处理器改回一律接管抢焦时先红
 * （11-01 设备轮 r4 判 FAIL 的正是后者：`requestFocus()` 在按键派发里静默无操作）。
 */
class FinishedRowLeftNavGuardTest {

    private val source by lazy {
        listOf("src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/settings/SettingsScreen.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 SettingsScreen.kt，守卫失效")
    }

    /**
     * 右栏共用按键处理器的全文：从锚点 `.onPreviewKeyEvent { event ->` 到首个与锚点行同缩进
     * （24 空格）且行尾就是 `}` 的 lambda 闭合行。
     *
     * 不用固定字符窗口：11-02 判据被 effectiveFocusedIndex 撑长后，700 窗口把兜底那句
     * 挤到窗外假红过一次——窗口只会静默被撑爆或截断，而按行定界要么恰好盖住整颗处理器，
     * 要么定不到界响红（返回 null，由用例里 `fail(...)` 报「接线没了/定界失效」）。
     * 锚点带 lambda 头部：import 那行 key.onPreviewKeyEvent 也含 ".onPreviewKeyEvent"，只找键名会锚错。
     */
    private fun handlerWindowOrNull(): String? {
        val anchor = ".onPreviewKeyEvent { event ->"
        val idx = source.indexOf(anchor)
        if (idx < 0) return null
        val rest = source.substring(idx)
        val close = Regex("\n {24}\\}").find(rest) ?: return null
        return rest.substring(0, close.range.last + 1)
    }

    /** 每张卡自己声明【左】给谁：最左交左列那一格，其余交左邻那张卡的抢焦位 */
    @Test
    fun `每张卡把左声明给左邻那张卡`() {
        assertTrue("卡片没声明【左】：按【左】还是走几何搜索，直接跳到左列",
            Regex("""focusProperties\s*\{\s*left\s*=""").containsMatchIn(source))
        assertTrue("落点没按位次问判据", source.contains("FinishedRowLeftNav.cardLeft("))
        assertTrue("左邻的落点不是相邻那张卡的抢焦位",
            Regex("""FinishedCardLeft\.PreviousCard\s*->\s*cardFocusers\.getValue\(ids\[index - 1\]\)""")
                .containsMatchIn(source))
        assertTrue("最左那张没把【左】交回左列那一格",
            Regex("""FinishedCardLeft\.Rail\s*->\s*railRequester""").containsMatchIn(source))
    }

    /** 焦点在本栏卡上时处理器必须放行；只在焦点不在卡上时才交回左列（BUG-1 的出口） */
    @Test
    fun `处理器只在焦点不在本栏卡上时接管`() {
        val window = handlerWindowOrNull() ?: return fail(
            "右栏的按键处理器没了或定界失效：焦点在按钮上按【左】会跳隔壁组（BUG-1 复发）"
        )
        assertTrue("接管与否没问判据：处理器又变成一律接管",
            window.contains("FinishedRowLeftNav.shouldInterceptLeft("))
        assertTrue("抢焦老路回来了：按键派发里 requestFocus 到卡片是静默无操作",
            !window.contains("card.requestFocus()"))
        assertTrue("左列兜底出口没了：焦点不在卡上时按【左】会没人接管",
            window.contains("railFocusers.getValue(selected).requestFocus()"))
    }

    /** 每张卡必须自报焦点，否则位次永远是 -1，处理器会把栏内的【左】也一并吞掉 */
    @Test
    fun `栏内每张卡自报焦点并挂上抢焦位`() {
        assertTrue("卡片没有把焦点回报给栏外：右栏算不出焦点位次，处理器会连栏内的左一起吞掉",
            Regex("""onFocusChanged\s*\{\s*cardFocused\[""").containsMatchIn(source))
        assertTrue("卡片没挂 FocusRequester：相邻那张卡没法把【左】的落点指过来",
            source.contains("focusRequester(cardFocusers"))
    }

    /** 跨 Tab 陈旧焦点防护：共用处理器必须拿当前 Tab 当闸门，不能裸读陈旧焦点地图 */
    @Test
    fun `跨Tab陈旧焦点防护已接线`() {
        val window = handlerWindowOrNull() ?: return fail(
            "右栏处理器没了或定界失效，防护无从挂起"
        )
        assertTrue("处理器没走跨 Tab 防护：切走「已看完」Tab 后残留焦点会让别的 Tab 按【左】回不到左列",
            window.contains("FinishedRowLeftNav.effectiveFocusedIndex("))
        assertTrue("防护没有以当前 Tab 为闸门（selected == SettingTab.FINISHED）",
            window.contains("selected == SettingTab.FINISHED"))
    }
}
