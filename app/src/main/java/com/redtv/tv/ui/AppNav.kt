package com.redtv.tv.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.redtv.tv.feature.detail.DetailScreen
import com.redtv.tv.feature.home.HomeScreen
import com.redtv.tv.feature.player.PlayerScreen
import com.redtv.tv.feature.settings.SettingsScreen
import java.net.URLEncoder

@Composable
fun AppNav() {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onVideoClick = { id -> navController.navigate("detail/$id") },
                onResumeWatch = { videoId, ep, sec ->
                    navController.navigate("player/$videoId/$ep/$sec")
                },
                onOpenSettings = { navController.navigate("settings") }
            )
        }
        composable("settings") {
            SettingsScreen(onVideoClick = { id -> navController.navigate("detail/$id") })
        }
        composable(
            route = "detail/{videoId}",
            arguments = listOf(navArgument("videoId") { type = NavType.LongType })
        ) { entry ->
            val videoId = entry.arguments!!.getLong("videoId")
            DetailScreen(
                videoId = videoId,
                onPlay = { ep, sec, lineKey ->
                    val query = lineKey?.let {
                        "?lineKey=" + URLEncoder.encode(it, "UTF-8")
                    }.orEmpty()
                    navController.navigate("player/$videoId/$ep/$sec$query")
                },
                // 条目在停留期间被清退：退回首页（inclusive=false 保留 home），提示条由首页接住
                onGone = { navController.popBackStack("home", false) }
            )
        }
        composable(
            route = "player/{videoId}/{episodeIndex}/{resumeSec}?lineKey={lineKey}",
            arguments = listOf(
                navArgument("videoId") { type = NavType.LongType },
                navArgument("episodeIndex") { type = NavType.IntType },
                navArgument("resumeSec") { type = NavType.IntType },
                navArgument("lineKey") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { entry ->
            val args = entry.arguments!!
            PlayerScreen(
                videoId = args.getLong("videoId"),
                episodeIndex = args.getInt("episodeIndex"),
                resumeSec = args.getInt("resumeSec"),
                lineKey = args.getString("lineKey"),
                onBack = { navController.popBackStack() },
                // 首页"继续观看"卡片是直接进播放器的，这条路上没有详情页可退——一律回首页
                onGone = { navController.popBackStack("home", false) }
            )
        }
    }
}
