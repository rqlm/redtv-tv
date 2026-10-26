package com.redtv.tv.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
