package com.redtv.tv.feature.player

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 守住播放页的重组边界（P1-A）。
 *
 * [PlayerSession.positionMs] / [PlayerSession.durationMs] 等进度字段在 [PlayerPlaybackEffects]
 * 里每 500ms 写入一次。若主组合 [PlayerScreen] 在自身组合体里直接读取这些字段，整页就会按
 * 500ms 节奏持续重组，连 [PlayerSurface] 与按键处理一起重算。这些读取必须下沉到负责渲染 OSD
 * 的子组合（[PlayerOsdHost] → [PlayerOsd]）内部，让高频变化只重组那个小分区。
 *
 * 重组次数无法在 JVM 单测里直接测量，这里用源码守卫把这条不变量钉住——与
 * [PlayerFeatureGuardTest] 同模式：把"结构性不变量"变成可执行的断言，防止回潮。
 *
 * 匹配口径：只算"读取"，不算"写入"。`session.x = ...` 是赋值（在 LaunchedEffect / 按键回调里
 * 写状态，不是组合体里读），用 `(?!\s*=)` 排除，避免把合法的写操作误判成违规读取。
 */
class PlayerRecompositionGuardTest {

    /** 主组合 PlayerScreen 不得在组合体里直接读取 session 的 UI 格子（高频进度 + 播放状态）。 */
    @Test
    fun `PlayerScreen 主组合不得直接读取 session 的 UI 状态字段`() {
        val screen = File("src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt")
        assertTrue("找不到 PlayerScreen.kt：${screen.absolutePath}", screen.isFile)

        val text = screen.readText()
        val offenders = SESSION_UI_READ.findAll(text).map { it.value }.toList()

        assertTrue(
            "PlayerScreen 主组合直接读取了 session 的 UI 状态字段 $offenders。" +
                "这些字段由 PlayerSession 高频/状态驱动，直接读会让整页持续重组；" +
                "应全部下沉到 PlayerOsdHost（→ PlayerOsd）内部读取。",
            offenders.isEmpty()
        )
    }

    /** 高频状态读取必须有下沉落点：PlayerOsdHost 承载这些读取，再转交给 PlayerOsd。 */
    @Test
    fun `PlayerOsdHost 已定义并承载 session 状态的读取`() {
        val osd = File("src/main/java/com/redtv/tv/feature/player/PlayerOsd.kt")
        assertTrue("找不到 PlayerOsd.kt：${osd.absolutePath}", osd.isFile)

        val text = osd.readText()
        assertTrue(
            "PlayerOsdHost 未定义：高频 session 状态读取没有下沉落点，PlayerScreen 无处可传 session。",
            text.contains("fun PlayerOsdHost")
        )
    }

    private companion object {
        // PlayerScreen 组合体里不应出现的 session 字段"读取"（写入 `session.x =` 已被排除）。
        val SESSION_UI_READ = Regex(
            """session\.(positionMs|durationMs|pendingSeekMs|buffering|seriesEnded|userPaused|playing|flashText)\b(?!\s*=)"""
        )
    }
}
