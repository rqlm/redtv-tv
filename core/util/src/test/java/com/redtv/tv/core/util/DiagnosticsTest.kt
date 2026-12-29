package com.redtv.tv.core.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 2026-12-18 诊断增强单测：日志落盘脱敏、崩溃记录落盘与「关于」页摘要读取。
 */
class DiagnosticsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun structuredEventIsRecordedOncePerSink() {
        val dir = tmp.newFolder("events")
        DiagnosticLog.init(dir)
        RedLogger.clear()
        try {
            RedLogger.event("Player", "ready", videoId = 42)
            val marker = "event=ready | videoId=42"
            assertEquals(1, RedLogger.snapshot().count { marker in it })
            assertEquals(1, File(dir, "diagnostics.log").readLines().count { marker in it })
        } finally {
            RedLogger.clear()
        }
    }

    @Test
    fun `日志落盘前经过 LogSafe 脱敏且保留主机`() {
        val dir = tmp.newFolder("diag")
        DiagnosticLog.init(dir)
        DiagnosticLog.append("[D] [main] Source: 拉取 https://api.apibdzy.com/api.php/provide/vod/?token=abc123&sign=xyz 完成")
        val text = File(dir, "diagnostics.log").readText(Charsets.UTF_8)
        assertTrue("普通文本应保留：$text", text.contains("拉取"))
        assertTrue("主机应保留便于定位：$text", text.contains("api.apibdzy.com"))
        assertFalse("token 不应落盘：$text", text.contains("abc123"))
        assertFalse("sign 不应落盘：$text", text.contains("sign=xyz"))
    }

    @Test
    fun `崩溃记录写盘并可读出首行摘要`() {
        val dir = tmp.newFolder("crash")
        CrashRecorder.write(dir, Thread.currentThread(), IllegalStateException("boom-测试"))
        val files = dir.listFiles { f -> f.name.startsWith("crash-") }
        assertNotNull(files)
        assertEquals(1, files!!.size)
        val content = files[0].readText(Charsets.UTF_8)
        assertTrue(content.contains("exception=java.lang.IllegalStateException: boom-测试"))
        assertTrue(content.contains("stack:"))

        val summary = CrashRecorder.latestSummary(dir)
        assertNotNull(summary)
        assertTrue("摘要应带异常类型与消息：$summary", summary!!.contains("IllegalStateException: boom-测试"))
    }

    @Test
    fun `没有崩溃记录时摘要为空`() {
        val dir = tmp.newFolder("empty")
        assertNull(CrashRecorder.latestSummary(dir))
    }

    @Test
    fun `崩溃记录只保留最近五份`() {
        val dir = tmp.newFolder("prune")
        repeat(7) { i ->
            File(dir, "crash-20260101-00000$i.log").writeText("time=2026-01-01 00:00:0$i\nexception=E$i\n")
        }
        CrashRecorder.write(dir, Thread.currentThread(), RuntimeException("latest"))
        val files = dir.listFiles { f -> f.name.startsWith("crash-") }!!
        assertEquals(5, files.size)
        assertTrue("最新一份必须在：${files.map { it.name }}", files.any { it.name.startsWith("crash-2026") && it.name != "crash-20260101-000000.log" })
    }
}
