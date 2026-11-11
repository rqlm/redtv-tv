package com.redtv.tv.core.di

import kotlinx.coroutines.flow.StateFlow

/**
 * VM 层需要消费的进程级清单：片库迁移就绪信号、下架提示、片库重建横幅，以及触发的初始化重跑。
 *
 * 拆出动因：首页/Player/Detail 三个 VM 直接读写 ServiceLocator 的全局 StateFlow，
 * VM 就与全局对象焊死了——测试要么 mockkObject 整张全局表（HomeViewModelTest），
 * 要么直接在真实流上跑、依赖测试顺序规避污染（PlayerViewModelTest、DetailViewModelTest 的真实 videoGoneNotice）。
 * 接口化之后 VM 经构造注入拿到可替换视图：生产用 [ServiceLocatorNoticer] 委托全局单例，
 * 测试传替身——流实例仍是进程级唯一来源，VM 不再依赖"全局性"，测试之间不再互相踩。
 */
interface AppNoticer {

    /** 迁移链跑完即置真（只表达"跑完了"，不表达片库可用） */
    val libraryReady: StateFlow<Boolean>

    /** 下架条目提示：null = 无待显示提示 */
    val videoGoneNotice: StateFlow<String?>

    /** 片库重建横幅文案：null = 无 */
    val libraryRecoveryNotice: StateFlow<String?>

    fun notifyVideoGone(title: String?)

    fun consumeVideoGoneNotice()

    fun acknowledgeLibraryRecovery()

    fun retryInitialize()
}
