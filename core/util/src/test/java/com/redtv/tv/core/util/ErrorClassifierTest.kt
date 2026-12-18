package com.redtv.tv.core.util

import org.junit.Assert.assertEquals
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Test

/** ErrorClassifier 纯函数行为：一测试一行为，AAA */
class ErrorClassifierTest {

    @Test
    fun `offline takes priority over any exception type`() {
        //拔线后 OkHttp 抛 IOException，但根因是没网，必须报断网文案
        val result = ErrorClassifier.classify(IOException("failed to connect"), isOnline = false)
        assertEquals(ErrorClassifier.OFFLINE_MSG, result)
    }

    @Test
    fun `offline with null throwable still returns offline message`() {
        val result = ErrorClassifier.classify(null, isOnline = false)
        assertEquals(ErrorClassifier.OFFLINE_MSG, result)
    }

    @Test
    fun `unknown host maps to dns message when online`() {
        val result = ErrorClassifier.classify(UnknownHostException("no such host"), isOnline = true)
        assertEquals("网络解析失败，请检查网络后重试", result)
    }

    @Test
    fun `socket timeout maps to timeout message when online`() {
        val result = ErrorClassifier.classify(SocketTimeoutException("timeout"), isOnline = true)
        assertEquals("网络响应超时，请稍后重试", result)
    }

    @Test
    fun `generic io exception maps to network error when online`() {
        val result = ErrorClassifier.classify(ConnectException("refused"), isOnline = true)
        assertEquals("网络异常，请稍后重试", result)
    }

    @Test
    fun `non io exception falls back to caller message`() {
        val result = ErrorClassifier.classify(
            IllegalStateException("db broken"),
            isOnline = true,
            fallback = "数据初始化未完成，请检查网络后重试"
        )
        assertEquals("数据初始化未完成，请检查网络后重试", result)
    }

    @Test
    fun `null throwable online falls back to default message`() {
        val result = ErrorClassifier.classify(null, isOnline = true)
        assertEquals("加载失败，请重试", result)
    }
}
