package com.redtv.tv.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSafeTest {

    @Test
    fun `查询串一律不进日志`() {
        val out = LogSafe.url("https://api.apibdzy.com/api.php/provide/vod/?token=abc123&ts=1700000000&sign=deadbeef")
        assertFalse(out.contains("abc123"))
        assertFalse(out.contains("sign"))
        assertTrue(out.contains("api.apibdzy.com"))
    }

    @Test
    fun `带鉴权参数的播放地址只留主机与第一段`() {
        val out = LogSafe.url("https://vip.frhdzw.com/2025/01/ep01.m3u8?token=XYZ&valid=9999999999")
        assertEquals("https://vip.frhdzw.com/2025…(路径共 17 字符)", out)
        assertFalse(out.contains("XYZ"))
    }

    @Test
    fun `锚点也丢掉`() {
        assertFalse(LogSafe.url("https://hhzyapi.com/api.php/provide/vod/#frag").contains("frag"))
    }

    @Test
    fun `没有协议头的串按普通文本截断`() {
        val out = LogSafe.url("api.hhzyapi.com/maccms.php")
        assertEquals("api.hhzyapi.com/maccms.php", out)
    }

    @Test
    fun `空地址给个明确字样而不是空字符串`() {
        assertEquals("（空）", LogSafe.url(""))
        assertEquals("（空）", LogSafe.url(null))
    }

    @Test
    fun `只有主机没有路径时不画蛇添足`() {
        assertEquals("https://cj.lziapi.com", LogSafe.url("https://cj.lziapi.com"))
    }

    @Test
    fun `文本截断带出原始长度`() {
        val long = "x".repeat(500)
        val out = LogSafe.text(long, 200)
        assertTrue(out.startsWith("x".repeat(200)))
        assertTrue(out.contains("共 500 字符"))
    }

    @Test
    fun `短文本原样返回`() {
        assertEquals("连接超时", LogSafe.text("连接超时", 200))
    }

    @Test
    fun `异常消息里夹的地址也一并收口`() {
        // okhttp 的 "no protocol: xxx" 会把整条请求地址抄进 message，而这个串会直接进 UI 错误文案
        val out = LogSafe.message("no protocol: https://play.cdn.com/m3u8/a.m3u8?token=SECRET&valid=99")
        assertFalse(out.contains("SECRET"))
        assertFalse(out.contains("valid=99"))
        assertTrue(out.contains("https://play.cdn.com/m3u8"))
    }

    @Test
    fun `不含地址的异常消息原样保留`() {
        // 打码打到读不出问题就本末倒置了：短句照常输出
        assertEquals("Connection reset", LogSafe.message("Connection reset"))
    }
}
