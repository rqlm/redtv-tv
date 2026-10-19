package com.redtv.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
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
import com.redtv.tv.feature.settings.AddSourceScreen
import com.redtv.tv.feature.settings.ReviewScreen
import com.redtv.tv.feature.settings.SettingsScreen
import com.redtv.tv.feature.settings.SettingsViewModel

@Composable
fun AppNav() {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onVideoClick = { id -> navController.navigate("detail/$id") },
                onResumeWatch = { videoId, ep, sec ->
                    navController.navigate(
                        PlayerBackPlan.playerRoute(videoId, ep, sec, lineKey = null, fromDetail = false)
                    )
                },
                onOpenSettings = { navController.navigate("settings") }
            )
        }
        composable("settings") {
            SettingsScreen(
                // 页头上那颗可见的「‹ 返回」：遥控器 BACK 一直能用，但老人看不见出口
                onBack = { navController.popBackStack() },
                onVideoClick = { id -> navController.navigate("detail/$id") },
                onAddSource = { navController.navigate("settings/add-source") },
                onOpenReview = { navController.navigate("settings/review") }
            )
        }
        composable("settings/review") {
            // 复查页自己一个 ViewModel：队列是快照，退回设置页只需要刷新"待查几部"那一个数
            ReviewScreen(onBack = { navController.popBackStack() })
        }
        composable("settings/add-source") { entry ->
            // 共用设置页那一份 ViewModel：填写页存进的状态（名称/地址/反馈）退回时还在，
            // 各自 new 一个的话，退回来的列表就不会带上刚保存的那一条。
            // getBackStackEntry 要跟着这一格的 entry 记住：它每次重组都新取一个 store，导航状态就散了。
            val settingsEntry = remember(entry) { navController.getBackStackEntry("settings") }
            AddSourceScreen(
                onBack = { navController.popBackStack() },
                viewModel = viewModel(
                    viewModelStoreOwner = settingsEntry,
                    factory = SettingsViewModel.Factory
                )
            )
        }
        composable(
            route = "detail/{videoId}",
            arguments = listOf(navArgument("videoId") { type = NavType.LongType })
        ) { entry ->
            val videoId = entry.arguments!!.getLong("videoId")
            DetailScreen(
                videoId = videoId,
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
