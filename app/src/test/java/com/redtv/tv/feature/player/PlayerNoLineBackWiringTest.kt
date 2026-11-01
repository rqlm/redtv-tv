package com.redtv.tv.feature.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 需求#5（2026-11-01）「所有线路都无法播放时退出播放器、回到详情页」的接线守卫。
 *
 * 退回这个动作只有 `onBack()` 一条路（`AppNav` 里它按 fromDetail 分叉成「退一页」或「改开详情页」），
 * 而触发它只能认 `noPlayableLine` 这一格：errorMessage 同时罩着断网、本集暂无其他线路、读详情失败，
 * 照它退会把还能救的场面踢成"这一部打不开"。Compose 侧没有 Robolectric，这两条只能守源码结构。
 */
class PlayerNoLineBackWiringTest {

    private val source: String = listOf(
        "src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt",
        "app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt"
    ).map(::File).firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
        ?: error("找不到 PlayerScreen.kt，守卫失效")

    @Test
    fun `自动退回只挂在这一格上`() {
        val n = Regex("""LaunchedEffect\(\s*state\.noPlayableLine\s*\)""").findAll(source).count()
        assertEquals("终态退回详情页的等待协程只许有一处", 1, n)
    }

    @Test
    fun `等待之后走的是页头传入的返回`() {
        val start = source.indexOf("LaunchedEffect(state.noPlayableLine)")
        assertTrue(start >= 0)
        val block = source.substring(start, minOf(start + 240, source.length))
        assertTrue("得先给一句读完的时间：$block", block.contains("delay("))
        assertTrue("退回只能走 onBack，别在播放器里自己拼路由：$block", block.contains("onBack()"))
    }
}
