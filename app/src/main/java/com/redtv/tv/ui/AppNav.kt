package com.redtv.tv.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.redtv.tv.feature.browse.BrowseScreen
import com.redtv.tv.feature.detail.DetailScreen
import com.redtv.tv.feature.home.HomeScreen
import com.redtv.tv.feature.player.PlayerScreen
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
                }
            )
        }
        composable("browse") {
            BrowseScreen(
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
                onPlay = { ep, sec, lineKey ->
                    val query = lineKey?.let {
                        "?lineKey=" + URLEncoder.encode(it, "UTF-8")
                    }.orEmpty()
                    navController.navigate("player/$videoId/$ep/$sec$query")
                },
                onBack = { navController.popBackStack() }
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
                onBack = { navController.popBackStack() }
            )
        }
    }
}
