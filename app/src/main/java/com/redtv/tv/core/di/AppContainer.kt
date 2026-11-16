package com.redtv.tv.core.di

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.redtv.tv.RedtvApp
import com.redtv.tv.core.data.CollectSchedulePort
import com.redtv.tv.core.data.LibraryBackup
import com.redtv.tv.core.data.LocalRepository
import com.redtv.tv.core.data.PlaybackPort

/**
 * 进程级依赖容器：feature 层的 ViewModel 只从这里取依赖，不再直接引用 [com.redtv.tv.ServiceLocator]。
 *
 * 生产装配在 [RedtvApp.onCreate]（[com.redtv.tv.ServiceLocator.init] 之后，取的是同一组进程级实例）；
 * 测试可自行构造替身容器，VM 构造签名里不再有指向全局单例的默认值。
 *
 * [playback]/[collectSchedule] 是采集侧端口（AR-03）：播放页经它们通知采集让路/排单，
 * 不再直接 import core.spider，实现由 spider 侧 object 提供。
 */
class AppContainer(
    val repository: LocalRepository,
    val backup: LibraryBackup,
    val noticed: AppNoticer,
    val playback: PlaybackPort,
    val collectSchedule: CollectSchedulePort
)

/**
 * 依赖容器的注入缝（P1-C）：测试可经 CompositionLocalProvider(LocalAppContainer provides ...)
 * 覆盖为替身容器，无需真实 RedtvApp；生产默认走 RedtvApp 上的进程级实例。
 */
internal val LocalAppContainer = staticCompositionLocalOf<AppContainer?> { null }

/**
 * 取当前进程的依赖容器。
 *
 * 先查注入缝（测试覆盖），未覆盖时从 [RedtvApp] 取。容器未装配（ServiceLocator.init 尚未
 * 完成或 Application 不是 [RedtvApp]）时给出可读诊断，而非裸 UninitializedPropertyAccessException
 * 或 ClassCastException，便于定位装配顺序问题。
 */
@Composable
fun rememberAppContainer(): AppContainer {
    val provided = LocalAppContainer.current
    if (provided != null) return provided

    val context = LocalContext.current
    val app = context.applicationContext as? RedtvApp
        ?: throw IllegalStateException(
            "依赖容器未装配：Application 不是 RedtvApp，无法取进程级依赖容器"
        )
    if (!app.isContainerInitialized) {
        throw IllegalStateException(
            "依赖容器未装配：RedtvApp.onCreate 的 ServiceLocator.init 尚未完成，container 未赋值"
        )
    }
    return remember(context) { app.container }
}