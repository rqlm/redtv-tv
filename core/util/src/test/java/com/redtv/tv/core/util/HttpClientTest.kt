package com.redtv.tv.core.util

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全 App 共用 HTTP 出口的各档超时口径（采集 / 播放表探测 / 起播探测 / 测速）。
 *
 * callTimeout 是唯一能封顶"慢滴流响应"的开关：readTimeout 只管单次读取，
 * 服务器每隔 29 秒吐一个字节就能把采集批次的时间预算整个吃穿。
 */
class HttpClientTest {

    @Test
    fun `采集口径给整个调用封顶 60 秒`() {
        val client = HttpClient.cmsClient
        assertEquals(10_000, client.connectTimeoutMillis)
        assertEquals(30_000, client.readTimeoutMillis)
        assertEquals(60_000, client.callTimeoutMillis)
    }

    @Test
    fun `播放探测口径更紧，不能拖住播放页`() {
        val client = HttpClient.probeClient
        assertEquals(8_000, client.connectTimeoutMillis)
        assertEquals(8_000, client.readTimeoutMillis)
        assertEquals(12_000, client.callTimeoutMillis)
    }

    @Test
    fun `两档共用同一连接池`() {
        // newBuilder 派生才共享连接池；各自 Builder 会建出两套栈，正是这次收口要消掉的
        assertEquals(HttpClient.cmsClient.connectionPool, HttpClient.probeClient.connectionPool)
        assertEquals(HttpClient.cmsClient.dispatcher, HttpClient.probeClient.dispatcher)
    }

    @Test
    fun `起播探测档单次封顶两秒`() {
        // 改前起播嗅探复用 probeClient 的 12s callTimeout，重试两次就是 24.4s——
        // 光探测就吃掉整条线路的预算。这一档就是为了让"探测"这件事有自己的独立上限。
        val client = HttpClient.startProbeClient
        assertEquals(2_000, client.connectTimeoutMillis)
        assertEquals(2_000, client.readTimeoutMillis)
        assertEquals(2_000, client.callTimeoutMillis)
    }

    @Test
    fun `起播探测档仍共用同一连接池`() {
        assertEquals(HttpClient.cmsClient.connectionPool, HttpClient.startProbeClient.connectionPool)
        assertEquals(HttpClient.cmsClient.dispatcher, HttpClient.startProbeClient.dispatcher)
    }

    @Test
    fun `证书普查档四项超时各四秒且不跟重定向`() {
        val client = HttpClient.certProbeClient
        assertEquals(4_000, client.connectTimeoutMillis)
        assertEquals(4_000, client.readTimeoutMillis)
        assertEquals(4_000, client.callTimeoutMillis)
        assertFalse("重定向会把别的主机的证书结论记到这台", client.followRedirects)
        assertFalse("SSL 重定向同理必须关掉", client.followSslRedirects)
    }

    @Test
    fun `证书普查档仍共用同一连接池`() {
        assertEquals(HttpClient.cmsClient.connectionPool, HttpClient.certProbeClient.connectionPool)
        assertEquals(HttpClient.cmsClient.dispatcher, HttpClient.certProbeClient.dispatcher)
    }

    /**
     * 测试 A「已取消续体不再 resume」：取消后 OkHttp 仍可能把排队中的回调送达（真机上是
     * call.cancel() 与响应到达的竞态）。回调里对已终结续体的 resume 必须被 isActive 守卫 +
     * ISE 兜底拦住，不能把 IllegalStateException 抛回回调线程把它打爆。
     */
    @Test
    fun `已取消续体的迟到回调既不 resume 也不对外抛`() = runBlocking {
        var captured: Callback? = null
        val call = mockk<Call>()
        every { call.enqueue(any()) } answers { captured = firstArg() }
        every { call.cancel() } returns Unit

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { HttpClient.awaitCall(call) }
        deferred.cancel()
        deferred.join()
        captured!!.onResponse(call, Response.Builder()
            .request(Request.Builder().url("https://stub.local").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("late").build())
        var thrown: Throwable? = null
        try {
            captured!!.onFailure(call, IOException("canceled"))
        } catch (e: Throwable) {
            thrown = e
        }
        assertNull("已终结续体上的迟到回调不得把异常抛回调用方线程", thrown)
        assertTrue(deferred.isCancelled)
    }

    /**
     * 测试 B「call.cancel() 真实触发」：协程取消必须同步传导到 OkHttp Call（断 socket），
     * 且等待点以 CancellationException 传播——不被 onFailure 的 IOException 改写或吞掉。
     * 这条就是 speedGet 可取消化的本体：旧 execute() 在取消后只能干等 callTimeout 4s。
     */
    @Test
    fun `协程取消真实取消 Call 且取消异常不被 IOException 吞掉`() = runBlocking {
        val call = mockk<Call>()
        every { call.enqueue(any()) } returns Unit
        every { call.cancel() } returns Unit

        // 不能用被取消父协程里的 deferred.await() 取挂起点异常：await 会先抛父 Job 自己的
        // JobCancellationException，根因被掩掉。用独立 completable 接住 awaitCall 抛出的那一个
        val thrown = CompletableDeferred<Throwable?>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val failure = runCatching { HttpClient.awaitCall(call) }.exceptionOrNull()
            thrown.complete(failure)
        }
        job.cancel()

        verify(atLeast = 1) { call.cancel() }
        val failure = thrown.await()
        assertTrue("取消必须以 CancellationException 向上抛，不能降格成 IOException 失败",
            failure is CancellationException)
        assertFalse(failure is IOException && failure !is CancellationException)
    }
}
