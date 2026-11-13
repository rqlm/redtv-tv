package com.redtv.tv.core.util

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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

    // L4 阶段 B：拆出 :core:util 后这些成员的消费方（spider/app 播放器与图片加载）都在模块外，
    // internal 不再够用，整体升为 public
    val cmsClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // readTimeout 只约束"单次读取"，慢滴流的响应能一直续下去。采集/回填批次是按时间预算排的
            // （回填单批 8 分钟），一个卡死的请求就能把预算吃穿、整批白跑，所以给整个调用封顶。
            // 60 秒远高于正常返回耗时，只切病理响应。
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /** 播放表探测/起播嗅探口径：8 秒足够，且不能拖住播放页 */
    val probeClient: OkHttpClient by lazy {
        cmsClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /** CMS 接口请求（带 UA，跟随重定向） */
    fun cmsGet(url: String, uaTail: String = ""): Response {
    val ua = CMS_UA + uaTail
    return cmsClient.newCall(build(url, ua)).execute()
}

    /**
     * 播放地址探测请求。刻意不带自定义 UA：CDN 对 m3u8/ts 的 UA 校验和 CMS 不是一套，
     * 换成浏览器 UA 有被拒的风险，沿用系统默认最稳。
     */
    fun probeGet(url: String): Response = probeClient.newCall(build(url, userAgent = null)).execute()

    /**
     * 起播前的类型探测档：单次整个调用封顶 2 秒。
     *
     * 与 probeClient 分开是因为口径不同——播放表探测可以慢（不在老人眼前），起播探测在起播链上，
     * 每多花一秒，用户多等一秒。预算分配留给 StreamProbe。
     */
    val startProbeClient: OkHttpClient by lazy {
        probeClient.newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(2, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 只取响应头，不读 body。挂起且**可取消**：改前这里走的是阻塞 execute()，
     * 用户按返回退出播放页时协程取消了、socket 却还在自己等 12 秒——换线时旧探测和新探测会撞在一起。
     *
     * @return 响应 Content-Type；响应里没这个头才返回 null。网络层失败**抛异常**（由调用方 StreamProbe
     * 捕获后计入重试、全失败保守按 HLS 并打一行日志），协程取消按取消传播，不吞
     */
    suspend fun probeContentType(url: String): String? =
        awaitCall(startProbeClient.newCall(build(url, userAgent = null))).use { it.header("Content-Type") }

    /**
     * 「阻塞 execute() → 可取消 enqueue()」的共用骨架：协程取消即 call.cancel() 断 socket——
     * 旧 speedGet 走 execute()，取消后只能干等 callTimeout 4 秒才脱身（测速的取消尾延来源）。
     * 两个回调都带 cont.isActive 守卫 + IllegalStateException 兜底：取消后迟到的响应与 cancel()
     * 竞速时可能抢先把续体终结，那时 resume 是空操作，不能把异常抛回回调线程。
     * Response 的生命周期归调用方（use/close），这里不代关 body。
     */
    suspend fun awaitCall(call: Call): Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        try {
                            cont.resumeWithException(e)
                        } catch (alreadyTerminated: IllegalStateException) {
                            // 并发取消抢先把续体终结了：这次 resume 是多余的，丢掉即可
                        }
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        try {
                            cont.resume(response)
                        } catch (alreadyTerminated: IllegalStateException) {
                            // 并发取消抢先把续体终结了：这次 resume 是多余的，丢掉即可
                        }
                    }
                }
            })
        }

    /**
     * 线路测速口径：详情页一进来就要出结果，所以单条封顶 3 秒——**慢本身就是这里要测的量**，
     * 拉不满预算只说明它慢，不该把详情页拖住。
     */
    val speedClient: OkHttpClient by lazy {
        probeClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 测速请求的 Call 形态：读体阶段要能掐断 socket 必须攥着 Call——本版 okhttp3.Response 不暴露 call
     * 成员（javap 实查 4.12.0 jar 无 call()/getCall()，Kotlin 侧 Unresolved reference），事后拿不回来。
     */
    fun speedCall(url: String): Call = speedClient.newCall(build(url, userAgent = null))

    /** 测速取字节：与 probeGet 同一套 UA/重定向口径，只是超时更紧。挂起且**可取消**：用户离开详情页时请求随协程取消即断，不再干等超时 */
    suspend fun speedGet(url: String): Response = awaitCall(speedCall(url))

    /**
     * 证书普查口径：只验样本 URL 自身主机的证书，4 秒封顶，**不跟任何重定向**——
     * 跟随跳转会把目标主机的证书结论记到本主机头上，恢复/降权都会打错对象。
     */
    val certProbeClient: OkHttpClient by lazy {
        probeClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** 正常返回即视为 TLS 握手成功；失败异常交给 [com.redtv.tv.core.util.CertTrust] 分类 */
    fun certProbe(url: String): Unit =
        certProbeClient.newCall(build(url, userAgent = null, head = true)).execute().close()

    private fun build(url: String, userAgent: String?, head: Boolean = false): Request = Request.Builder()
        .url(url)
        .apply { if (userAgent != null) header("User-Agent", userAgent) }
        .apply { if (head) head() else get() }
        .build()
}
