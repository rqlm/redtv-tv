package com.redtv.tv.core.di

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 仪器化测试用的进程级清单替身。
 *
 * 为什么不用 mockk：设备端 mockk 需要自附加 JVMTI agent，本机 emulator-5554 实测直接报
 * `IOException: Native-bridge agents unsupported: libmockkjvmtiagent.so`，整个类初始化即失败。
 * [AppNoticer] 本来就是为可替换而抽出的接口，手写一个最小实现即可，不引入任何测试框架依赖。
 */
class FakeAppNoticer(ready: Boolean = true) : AppNoticer {

    private val _libraryReady = MutableStateFlow(ready)
    override val libraryReady: StateFlow<Boolean> = _libraryReady.asStateFlow()

    override val videoGoneNotice: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()

    override val libraryRecoveryNotice: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()

    override fun notifyVideoGone(title: String?) = Unit

    override fun consumeVideoGoneNotice() = Unit

    override fun acknowledgeLibraryRecovery() = Unit

    override fun retryInitialize() = Unit
}
