package com.redtv.tv.core.util

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * 全 App 共用的 HTTP 出口。
 *
 * OkHttp 的连接池与调度线程是按 client 实例建的：此前 CMS 采集每 new 一个 CmsFetcher 就建一套，
 * HLS 探测和起播嗅探又各自用 HttpURLConnection，等于三套栈互不复用。这里收成一份，
 * 不同超时口径通过 newBuilder 派生（派生实例仍共享连接池）。
 */
object HttpClient {

    /** 部分 CMS（如天堂 dytt）拉黑自定义 UA 返回 403，采集统一用通用移动端 UA */
    private const val CMS_UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private val cms: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** 播放表探测/起播嗅探口径：8 秒足够，且不能拖住播放页 */
    private val probe: OkHttpClient by lazy {
        cms.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    /** CMS 接口请求（带 UA，跟随重定向） */
    fun cmsGet(url: String): Response = cms.newCall(build(url, CMS_UA)).execute()

    /**
     * 播放地址探测请求。刻意不带自定义 UA：CDN 对 m3u8/ts 的 UA 校验和 CMS 不是一套，
     * 换成浏览器 UA 有被拒的风险，沿用系统默认最稳。
     */
    fun probeGet(url: String): Response = probe.newCall(build(url, userAgent = null)).execute()

    private fun build(url: String, userAgent: String?): Request = Request.Builder()
        .url(url)
        .apply { if (userAgent != null) header("User-Agent", userAgent) }
        .get()
        .build()
}
