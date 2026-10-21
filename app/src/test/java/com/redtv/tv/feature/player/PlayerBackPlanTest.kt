package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Q1「从继续观看卡片进播放器，返回要落回这一部的详情页」。
 *
 * 判据只有「这一部是不是从详情页推进来的」，所以做成纯函数：
 * PlayerScreen/AppNav 要 Compose 与 NavController 运行环境，真机上一轮按键取证成本高一个数量级。
 */
class PlayerBackPlanTest {

    @Test
    fun `首页继续观看直进的播放器返回改开详情页`() {
        assertEquals(
            PlayerBackTarget.OpenDetail(videoId = 1234L),
            PlayerBackPlan.decide(videoId = 1234L, fromDetail = false)
        )
    }

    @Test
    fun `从详情页进来的播放器返回仍退一页`() {
        assertEquals(
            PlayerBackTarget.Pop,
            PlayerBackPlan.decide(videoId = 1234L, fromDetail = true)
        )
    }

    @Test
    fun `详情页路由带的是这一部的id`() {
        assertEquals("detail/1234", PlayerBackPlan.detailRoute(1234L))
    }

    @Test
    fun `改跳详情页用的是播放器自己的片id不是上一页那一部`() {
        // 继续观看卡片与详情页可能指向不同的片：跳转目标必须跟播放器当前这一部走
        assertEquals(
            PlayerBackTarget.OpenDetail(videoId = 9L),
            PlayerBackPlan.decide(videoId = 9L, fromDetail = false)
        )
    }

    @Test
    fun `播放器路由的 fromDetail 写的是布尔字面量不是 1`() {
        // NavType.BoolType 只认 "true"/"false"，收到 "1" 抛异常；
        // 而 NavDeepLink 解析查询参数时把这个异常吞掉、直接丢掉该参数，defaultValue=false 悄悄赢。
        // 所以 =1 的后果不是崩，是「从详情页推进来的播放器被当成卡片直进」——退出去多压一格详情页。
        assertEquals(
            "player/1234/2/45?fromDetail=true",
            PlayerBackPlan.playerRoute(1234L, episodeIndex = 2, resumeSec = 45, lineKey = null, fromDetail = true)
        )
        assertEquals(
            "player/1234/2/45?fromDetail=false",
            PlayerBackPlan.playerRoute(1234L, episodeIndex = 2, resumeSec = 45, lineKey = null, fromDetail = false)
        )
    }

    @Test
    fun `播放器路由绝不出现 fromDetail 等于 1 或 0`() {
        listOf(true, false).forEach { fromDetail ->
            val route = PlayerBackPlan.playerRoute(7L, 1, 0, lineKey = null, fromDetail)
            assertFalse("路由把布尔写成了数字：$route", route.contains("fromDetail=1"))
            assertFalse("路由把布尔写成了数字：$route", route.contains("fromDetail=0"))
        }
    }

    @Test
    fun `播放器路由带上线路且中文线路名要转义`() {
        val route = PlayerBackPlan.playerRoute(
            videoId = 1234L, episodeIndex = 0, resumeSec = 0,
            lineKey = "线路 一", fromDetail = true
        )
        assertTrue(route, route.contains("lineKey="))
        assertFalse("未转义的空格会把查询串切坏：$route", route.contains(" "))
        // 参数顺序不参与 BoolType 解析，只钉住「两个参数都在」
        assertEquals(
            "player/1234/0/0?fromDetail=true&lineKey=%E7%BA%BF%E8%B7%AF+%E4%B8%80",
            route
        )
    }

    // --- 严重②：错误页/加载中/下架页的第一键【返回】不再空转 -------------------

    /**
     * BackHandler 本体在 composable 里，JVM 单测只能按同一条判据复演它的二选一：
     * OSD 真的在画面上 → 第一键只藏控制层；OSD 没显示 → 第一键必须直接走 onBack。
     */
    private fun firstBack(osdShown: Boolean): String =
        if (osdShown) "隐藏控制层" else "onBack"

    @Test
    fun `控制层可见且有流无错时 OSD 才算真的显示`() {
        assertTrue(
            PlayerBackPlan.osdShown(
                controlsVisible = true,
                streamUrl = "https://example.com/a.m3u8",
                errorMessage = null
            )
        )
    }

    @Test
    fun `正常播放页 OSD 显示时第一键只藏控制层`() {
        val osdShown = PlayerBackPlan.osdShown(
            controlsVisible = true,
            streamUrl = "https://example.com/a.m3u8",
            errorMessage = null
        )
        assertTrue(osdShown)
        assertEquals("隐藏控制层", firstBack(osdShown))
    }

    @Test
    fun `错误页的 OSD 不显示 第一键必须直接 onBack`() {
        val osdShown = PlayerBackPlan.osdShown(
            controlsVisible = true,
            streamUrl = "https://example.com/a.m3u8",
            errorMessage = "所有线路都无法播放"
        )
        assertFalse("错误页盖住了 OSD，没有可收的控制层", osdShown)
        assertEquals("onBack", firstBack(osdShown))
    }

    @Test
    fun `加载中或下架页没有流 第一键必须直接 onBack`() {
        val osdShown = PlayerBackPlan.osdShown(
            controlsVisible = true,
            streamUrl = null,
            errorMessage = null
        )
        assertFalse("加载中/下架页拿不到流，OSD 不会渲染", osdShown)
        assertEquals("onBack", firstBack(osdShown))
    }

    @Test
    fun `控制层已经隐藏时第一键必须直接 onBack`() {
        val osdShown = PlayerBackPlan.osdShown(
            controlsVisible = false,
            streamUrl = "https://example.com/a.m3u8",
            errorMessage = null
        )
        assertFalse(osdShown)
        assertEquals("onBack", firstBack(osdShown))
    }

    @Test
    fun `BACK 判定与 OSD 渲染守卫共用同一个 osdShown 条件`() {
        // 这条是本修复的本体：两处必须调用同一条判据，各写一份等价表达式下次漂移就会回来。
        // 组合体没有 JVM 测试基建（全局约束 8），所以这里对出货源码做结构守卫。
        val source = playerScreenSource().replace(Regex("\\s+"), " ")
        val call = "PlayerBackPlan.osdShown(controlsVisible, state.streamUrl, state.errorMessage)"
        assertEquals(
            "BackHandler 与 OSD 渲染守卫必须共用同一条判据",
            2,
            Regex(Regex.escape(call)).findAll(source).toList().size
        )
        assertTrue(
            "BackHandler 必须是「OSD 在显示→收起；否则→直接 onBack」",
            source.contains("BackHandler { if ($call) { controlsVisible = false } else { onBack() } }")
        )
        assertFalse(
            "PlayerScreen 里不许再留旧的三条件硬写",
            source.contains("controlsVisible && state.streamUrl != null && state.errorMessage == null")
        )
    }

    private fun playerScreenSource(): String =
        listOf(
            "src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt",
            "app/src/main/java/com/redtv/tv/feature/player/PlayerScreen.kt"
        ).map { File(it) }.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("找不到 PlayerScreen.kt——结构守卫失效（测试须从 app 模块或仓库根跑）")
}
