package com.redtv.tv.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
