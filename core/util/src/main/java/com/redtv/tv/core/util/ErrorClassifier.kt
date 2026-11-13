package com.redtv.tv.core.util

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 异常 → 老人可读中文提示的唯一映射点（纯函数，JVM 单测覆盖）。
 * 断网优先于异常类型：拔网线后 OkHttp 抛的是 IOException，但根因是"没网"不是"网络异常"。
 */
object ErrorClassifier {

    const val OFFLINE_MSG = "网络未连接，请检查网线或WiFi后重试"

    /** 下架条目的统一措辞：详情/播放页的"正在返回首页"和首页提示条得说同一件事 */
    fun goneNotice(title: String?, tail: String): String =
        (if (title.isNullOrEmpty()) "该影片已下架" else "《$title》已下架") + tail

    fun classify(t: Throwable?, isOnline: Boolean, fallback: String = "加载失败，请重试"): String = when {
        !isOnline -> OFFLINE_MSG
        t is UnknownHostException -> "网络解析失败，请检查网络后重试"
        t is SocketTimeoutException -> "网络响应超时，请稍后重试"
        t is IOException -> "网络异常，请稍后重试"
        else -> fallback
    }
}
