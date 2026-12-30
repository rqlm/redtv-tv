package com.redtv.tv.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.redtv.tv.feature.detail.DetailScreen
import com.redtv.tv.feature.home.HomeScreen
import com.redtv.tv.feature.player.PlayerBackPlan
import com.redtv.tv.feature.player.PlayerBackTarget
import com.redtv.tv.feature.player.PlayerScreen
import com.redtv.tv.feature.search.SearchScreen
import com.redtv.tv.feature.settings.SettingsScreen
import com.redtv.tv.ui.theme.LocalMotionEnabled
import com.redtv.tv.ui.theme.Motion

private const val RENDERED_EPISODE = "renderedEpisode"

@Composable
fun AppNav() {
    val navController = rememberNavController()

    val animate = LocalMotionEnabled.current
    val background = MaterialTheme.colorScheme.background
    NavHost(
        navController = navController, startDestination = "home",
        modifier = Modifier.background(background),
        enterTransition = {
            when {
                !animate -> EnterTransition.None
                targetState.destination.route?.startsWith("player/") == true -> fadeIn(Motion.spec(Motion.Content))
                else -> fadeIn(Motion.spec(Motion.Page)) + slideInHorizontally(Motion.spec(Motion.Page)) { it / 32 }
            }
        },
        exitTransition = { if (animate) fadeOut(Motion.spec(Motion.Exit)) else ExitTransition.None },
        popEnterTransition = {
            if (animate) fadeIn(Motion.spec(Motion.Content)) else EnterTransition.None
        },
        popExitTransition = {
            when {
                !animate -> ExitTransition.None
                initialState.destination.route?.startsWith("player/") == true -> fadeOut(Motion.spec(Motion.Exit))
                else -> fadeOut(Motion.spec(Motion.Content)) + slideOutHorizontally(Motion.spec(Motion.Content)) { it / 32 }
            }
        }
    ) {
        composable("home") {
            HomeScreen(
                onVideoClick = { id -> navController.navigate("detail/$id") },
                onResumeWatch = { videoId, ep, sec ->
                    navController.navigate(
                        PlayerBackPlan.playerRoute(videoId, ep, sec, lineKey = null, fromDetail = false)
                    )
                },
                onOpenSettings = { navController.navigate("settings") },
                onOpenSearch = { navController.navigate("search") }
            )
        }
        composable("search") {
            SearchScreen(
                onVideoClick = { id -> navController.navigate("detail/$id") },
                onBack = { navController.popBackStack() }
            )
        }
        composable("settings") {
            SettingsScreen(
                // 页头上那颗可见的「‹ 返回」：遥控器 BACK 一直能用，但老人看不见出口
                onBack = { navController.popBackStack() },
                onVideoClick = { id -> navController.navigate("detail/$id") }
            )
        }
        composable(
            route = "detail/{videoId}",
            arguments = listOf(navArgument("videoId") { type = NavType.LongType })
        ) { entry ->
            val videoId = entry.arguments!!.getLong("videoId")
            DetailScreen(
                videoId = videoId,
                consumeRenderedEpisode = { entry.savedStateHandle.remove<Int>(RENDERED_EPISODE) },
                // 可见返回：这一页默认焦点在「开始播放」，按钮不抢焦点，只是给一个看得见的出口
                onBack = { navController.popBackStack() },
                onPlay = { ep, sec, lineKey ->
                    // 详情页推进来的播放器，返回就该退回详情页——fromDetail 是这个事实的唯一留痕
                    navController.navigate(
                        PlayerBackPlan.playerRoute(videoId, ep, sec, lineKey, fromDetail = true)
                    )
                },
                // 条目在停留期间被清退：退回首页（inclusive=false 保留 home），提示条由首页接住
                onGone = { navController.popBackStack("home", false) }
            )
        }
        composable(
            route = "player/{videoId}/{episodeIndex}/{resumeSec}" +
                "?lineKey={lineKey}&fromDetail={fromDetail}",
            arguments = listOf(
                navArgument("videoId") { type = NavType.LongType },
                navArgument("episodeIndex") { type = NavType.IntType },
                navArgument("resumeSec") { type = NavType.IntType },
                navArgument("lineKey") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("fromDetail") { type = NavType.BoolType; defaultValue = false }
            )
        ) { entry ->
            val args = entry.arguments!!
            val videoId = args.getLong("videoId")
            PlayerScreen(
                videoId = videoId,
                onEpisodeRendered = { episode ->
                    if (args.getBoolean("fromDetail") && navController.currentBackStackEntry == entry) {
                        navController.previousBackStackEntry?.savedStateHandle?.set(RENDERED_EPISODE, episode)
                    }
                },
                episodeIndex = args.getInt("episodeIndex"),
                resumeSec = args.getInt("resumeSec"),
                lineKey = args.getString("lineKey"),
                onBack = {
                    when (val target = PlayerBackPlan.decide(videoId, args.getBoolean("fromDetail"))) {
                        PlayerBackTarget.Pop -> navController.popBackStack()
                        // 先把自己这一格退掉，再压上详情页：栈变成 首页→详情，
                        // 详情页的返回仍旧回首页，不会出现"退回播放器"这种走不通的路
                        is PlayerBackTarget.OpenDetail -> {
                            navController.popBackStack()
                            navController.navigate(PlayerBackPlan.detailRoute(target.videoId))
                        }
                    }
                },
                // 首页"继续观看"卡片是直接进播放器的，这条路上没有详情页可退——一律回首页
                onGone = { navController.popBackStack("home", false) }
            )
        }
    }
}
