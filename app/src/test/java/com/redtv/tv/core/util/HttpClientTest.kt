package com.redtv.tv.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 全 App 共用 HTTP 出口的两档口径。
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
}
