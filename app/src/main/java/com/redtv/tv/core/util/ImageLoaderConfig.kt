package com.redtv.tv.core.util

import android.content.Context
import coil.Coil
import coil.ImageLoader

/**
 * Coil 全局图片加载器配置（蓝图 S3：Coil 配 ImageLoader + AsyncImage 声明 size()，连接池与 HttpClient 共享）。
 *
 * Coil 的 ImageLoader 本身会起一套自己的 OkHttpClient——默认情况下图片请求与 HttpClient 各建一套连接池、
 * 各一个调度线程池，等于同一条链路上跑两套网络栈。这里派生 [HttpClient] 的母本 client（`cmsClient`）：
 * `newBuilder()` 产出的实例仍然继承母本的连接池与 dispatcher 线程，从而与 CMS 采集/探测复用同一份网络栈。
 *
 * 注册点在 RedtvApp.onCreate（`ServiceLocator.init` 同一作用点）：冷启动唯一入口，早于任何图片加载。
 *
 * 内存下降的主要来源是调用点给 AsyncImage 声明 size()（按卡片实际像素解码，不再对 1080p 海报全量解码）→
 * 见 Components.kt VideoCard / DetailScreen.kt / HomeScreen.kt FeaturedBanner 三处调点。
 *
 * 除注入共享 OkHttpClient 外其余保持 Coil 默认（内存/磁盘缓存策略不变），不扩大改动范围、不清风行为。
 */
object ImageLoaderConfig {

    /** 与 HttpClient 共享连接池/调度线程的 ImageLoader */
    fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .okHttpClient(HttpClient.cmsClient.newBuilder().build())
        .build()

    /** 全局注册：让所有未显式传 imageLoader 的 AsyncImage/load 调用都用这一份 */
    fun install(context: Context) {
        Coil.setImageLoader(newImageLoader(context))
    }
}
