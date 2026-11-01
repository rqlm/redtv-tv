package com.redtv.tv.feature.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 需求#3（用户 2026-11-01）的接线守卫：详情页两处进播放器都必须走 ViewModel 的门，
 * 而且不许再从点击时的快照里取线路。
 *
 * 为什么是源码守卫而不是 Compose UI 测试：本模块没有 Robolectric / ui-test 依赖，
 * connectedAndroidTest 又是硬禁止（护片库）。门本身的排队语义由 DetailViewModelTest 钉，
 * 这里钉的是"页面还接着门"——有人把 requestPlay 换回直接 onPlay 时先红，不用等设备轮才发现。
 */
class DetailPlayGateWiringTest {

    private val source by lazy {
        listOf("src/main/java/com/redtv/tv/feature/detail/DetailScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/detail/DetailScreen.kt")
            .map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 DetailScreen.kt，守卫失效")
    }

    /** 大按钮 + 选集格子：两处都得走门，漏一处就是那条能绕过测速的门 */
    @Test
    fun `两处进播放器都走 requestPlay`() {
        assertEquals(
            "详情页应当有且只有大按钮和选集格子两处点播放，且都走 viewModel.requestPlay",
            2, Regex("""viewModel\.requestPlay""").findAll(source).count()
        )
    }

    /** 线路必须取放行那一刻的现值：从当前 line 直接 onPlay 等于播刚被判更慢的那条 */
    @Test
    fun `不把点击快照的线路递给播放器`() {
        val hit = Regex("""onPlay\([^)]*\bline\.lineKey""").find(source)
        assertFalse("发现直接把当前 line.lineKey 交给 onPlay 的写法：$hit", hit != null)
    }

    /** 等待态得上屏：不然用户按下按钮那几秒页面毫无交代，只会以为卡住了 */
    @Test
    fun `等待态在页面上有交代`() {
        assertTrue("详情页没读 state.waitingForSpeedTest：测速期间页面没有任何等待提示",
            source.contains("state.waitingForSpeedTest"))
    }
}
