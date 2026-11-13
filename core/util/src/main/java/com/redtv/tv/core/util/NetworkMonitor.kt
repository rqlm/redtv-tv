package com.redtv.tv.core.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全局网络状态监听：ConnectivityManager 回调驱动（零轮询），UI 收集 isOnline 即可。
 * 以 NET_CAPABILITY_INTERNET 为准而非 VALIDATED——TV 盒子常屏蔽谷歌连通性探测，
 * 等 VALIDATED 会把"能正常播放但探测不通"误判成断网。
 */
object NetworkMonitor {

    private const val TAG = "NetworkMonitor"

    private var cm: ConnectivityManager? = null

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { _isOnline.value = currentOnline() }
        override fun onLost(network: Network) { _isOnline.value = currentOnline() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            _isOnline.value = currentOnline()
        }
    }

    /** 幂等：进程启动时调用一次（ServiceLocator.init） */
    fun init(context: Context) {
        if (cm != null) return
        val service = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        cm = service
        _isOnline.value = currentOnline()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                service.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                @Suppress("DEPRECATION")
                service.registerNetworkCallback(request, callback)
            }
        }.onFailure {
            // 注册失败就只剩启动那一刻的快照：之后真断网也不会提示，必须留痕才查得出来
            Log.w(TAG, "网络回调注册失败，在线状态停留在启动快照: ${it.message}")
        }
    }

    /** activeNetwork 具备 INTERNET 能力即视为在线 */
    fun currentOnline(): Boolean {
        val service = cm ?: return true // 未初始化时不误报断网
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            // getActiveNetwork 是 API 23 才有的，而 minSdk=21：Android 5/6 的电视盒子上直接调用会 NoSuchMethodError
            @Suppress("DEPRECATION")
            return service.activeNetworkInfo?.isConnectedOrConnecting == true
        }
        val active = service.activeNetwork ?: return false
        val caps = service.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
