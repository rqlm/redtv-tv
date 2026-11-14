package com.redtv.tv.core.di

import androidx.compose.runtime.Composable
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
 * 不再直接 import `core.spider`，实现由 spider 侧 object 提供。
 */
class AppContainer(
    val repository: LocalRepository,
    val backup: LibraryBackup,
    val noticed: AppNoticer,
    val playback: PlaybackPort,
    val collectSchedule: CollectSchedulePort
)

/**
 * 取当前进程的依赖容器。
 *
 * Application 必须是 [RedtvApp]——生产由 manifest 指定，仪器化测试用的也是同一份 Application，
 * 因此这里不需要额外的 CompositionLocal 注入点。
 */
@Composable
fun rememberAppContainer(): AppContainer {
    val context = LocalContext.current
    return remember(context) {
        (context.applicationContext as RedtvApp).container
    }
}
