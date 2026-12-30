package com.redtv.tv.feature.player

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 页面级返回接线与面板的 Compose 测试互补，防止错误页再次启动自动退出。 */
class PlayerNoLineBackWiringTest {
    private val screen = File("src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt").readText()

    @Test
    fun `播放器错误页不再启动定时返回`() {
        assertFalse(Regex("""LaunchedEffect\([^)]*(noPlayableLine|errorMessage|failureState)[^)]*\)\s*\{[^}]*onBack\(""")
            .containsMatchIn(screen))
    }

    @Test
    fun `错误页有流或无流都能通过返回键直接选集`() {
        for (url in listOf(null, "https://fixture.test/episode")) {
            assertFalse(PlayerBackPlan.osdShown(true, url, "播放失败"))
        }
        assertTrue(PlayerBackPlan.decide(1L, fromDetail = true) is PlayerBackTarget.Pop)
        assertTrue(PlayerBackPlan.decide(1L, fromDetail = false) is PlayerBackTarget.OpenDetail)
    }
}