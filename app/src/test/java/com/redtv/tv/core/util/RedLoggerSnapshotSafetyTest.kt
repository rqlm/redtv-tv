package com.redtv.tv.core.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R6 验收：快照导出前跑 LogSafe 过滤。
 *
 * RedLogger 的 record 是「原样进缓冲」，调用点即便漏走 LogSafe，导出文本也必须不带明文 URL/query。
 * 这里只验证「出口」这一层兜底：写入带鉴权参数的地址，snapshotText / 稳定性摘要均不得漏出 token/sign。
 */
class RedLoggerSnapshotSafetyTest {

    @Before
    fun setup() {
        // object 单例，测试间共享缓冲，先清空避免交叉污染
        RedLogger.clear()
    }

    @Test
    fun `快照导出前URL被LogSafe收口`() {
        RedLogger.d(
            "Source",
            "源站 https://api.apibdzy.com/api.php/provide/vod/?token=abc123&sign=xyz 抓取"
        )

        val out = RedLogger.snapshotText(12)

        assertFalse("token 不应出现在导出快照里：$out", out.contains("abc123"))
        assertFalse("签名参数不应出现在导出快照里：$out", out.contains("sign=xyz"))
        assertTrue("主机应保留便于定位：$out", out.contains("api.apibdzy.com"))
    }

    @Test
    fun `不含地址的日志行原样保留`() {
        RedLogger.d("Source", "采集完成 共 128 条")

        val out = RedLogger.snapshotText(12)

        assertTrue("普通日志不该被打码：$out", out.contains("采集完成 共 128 条"))
    }

    @Test
    fun `稳定性摘要里的地址也被收口`() {
        RedLogger.i("PlayerStall", "触发换线 https://vip.cdn.com/x/ep01.m3u8?token=SECRET")

        val out = PlayerDiagnostics.summarizeRecent(12)

        assertFalse("稳定性摘要不应漏出 token：$out", out.contains("SECRET"))
    }
}
