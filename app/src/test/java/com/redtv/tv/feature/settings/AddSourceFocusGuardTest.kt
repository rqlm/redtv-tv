package com.redtv.tv.feature.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DEF-S1-A 的接线守卫：加接口页必须一进来就把焦点交给「接口名称」输入框。
 *
 * 为什么是源码守卫而不是 Compose UI 测试：本模块没有 Robolectric / ui-test 依赖，
 * connectedAndroidTest 又是硬禁止（护片库）。实际焦点是否落地由雷电设备轮用
 * uiautomator dump 的 `focused="true"` 取证；这里钉的是"接线还在"——
 * 有人把 FocusRequester 或首帧 requestFocus 摘掉时先红，不用等设备轮才发现。
 */
class AddSourceFocusGuardTest {

    private val source by lazy {
        listOf("src/main/java/com/redtv/tv/feature/settings/AddSourceScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/settings/AddSourceScreen.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 AddSourceScreen.kt，守卫失效")
    }

    /** 名称输入框（value = state.sourceName 那一格）必须挂上 FocusRequester，否则进页后无处可落 */
    @Test
    fun `名称输入框挂上 FocusRequester`() {
        val nameFieldStart = source.indexOf("value = state.sourceName")
        assertTrue("找不到名称输入框，守卫失效", nameFieldStart >= 0)
        val urlFieldStart = source.indexOf("value = state.sourceUrl", nameFieldStart)
        assertTrue("找不到地址输入框，守卫失效", urlFieldStart > nameFieldStart)
        val nameField = source.substring(nameFieldStart, urlFieldStart)
        assertTrue("名称输入框没挂 focusRequester：进页后焦点悬空，第一个下会落到顶栏返回", nameField.contains("focusRequester("))
    }

    /** 只挂着 requester 不算数，进页首帧必须主动请求一次 */
    @Test
    fun `进页首帧主动请求焦点`() {
        val effect = Regex("""LaunchedEffect\(Unit\)\s*\{[^}]*requestFocus\(\)""")
        assertTrue("进加接口页没有首帧 requestFocus：焦点仍停在设置页，确定键会直接退出", effect.containsMatchIn(source))
    }
}
