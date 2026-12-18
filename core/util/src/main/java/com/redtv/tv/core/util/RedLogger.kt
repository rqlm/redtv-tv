package com.redtv.tv.core.util

import android.util.Log
// L4 阶段 B：本模块拆出后吃自己的 BuildConfig（buildFeatures.buildConfig=true）。
// library 的 debug/release 变体随消费者 app 对齐，DEBUG 语义与原来用 app 的一致
import com.redtv.tv.core.util.BuildConfig
import java.util.ArrayDeque

object RedLogger {
    private const val TAG_PREFIX = "redtv"
    // 2026-12-18 诊断增强：环形缓冲 200→400 行，并同步落盘（见 DiagnosticLog）
    private const val MAX_LOG_LINES = 400
    private val ringBuffer = ArrayDeque<String>()

    fun v(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.v("$TAG_PREFIX/$tag", message, throwable)
        record("V", tag, message, throwable)
    }

    fun d(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.d("$TAG_PREFIX/$tag", message, throwable)
        record("D", tag, message, throwable)
    }

    fun i(tag: String, message: String, throwable: Throwable? = null) {
        Log.i("$TAG_PREFIX/$tag", message, throwable)
        record("I", tag, message, throwable)
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        Log.w("$TAG_PREFIX/$tag", message, throwable)
        record("W", tag, message, throwable)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e("$TAG_PREFIX/$tag", message, throwable)
        record("E", tag, message, throwable)
    }

    /** 结构化事件日志，便于快速 grep / 过滤：event=... | videoId=... */
    fun event(
        tag: String,
        event: String,
        videoId: Long? = null,
        episodeIndex: Int? = null,
        lineKey: String? = null,
        reason: String? = null,
        resumeSec: Int? = null,
        online: Boolean? = null,
        extra: Map<String, Any?> = emptyMap()
    ) {
        val parts = buildList {
            add("event=$event")
            if (videoId != null) add("videoId=$videoId")
            if (episodeIndex != null) add("episodeIndex=$episodeIndex")
            if (lineKey != null) add("lineKey=$lineKey")
            if (reason != null) add("reason=$reason")
            if (resumeSec != null) add("resumeSec=$resumeSec")
            if (online != null) add("online=$online")
            for ((key, value) in extra) {
                add("$key=${value ?: "null"}")
            }
            add("ts=${System.currentTimeMillis()}")
        }
        val formatted = parts.joinToString(" | ")
        i(tag, formatted)
        record("I", tag, formatted, null)
    }

    fun snapshot(limit: Int = 100): List<String> = synchronized(ringBuffer) {
        val size = minOf(limit, ringBuffer.size)
        ringBuffer.toList().takeLast(size)
    }

    /** 导出文本。逐行过 [LogSafe.message] 收口：即便某个调用点没走 LogSafe，快照也不带明文 URL/query。 */
    fun snapshotText(limit: Int = 100): String =
        snapshot(limit).joinToString(separator = "\n") { line -> LogSafe.message(line) }

    fun clear() {
        synchronized(ringBuffer) {
            ringBuffer.clear()
        }
    }

    private fun record(level: String, tag: String, message: String, throwable: Throwable?) {
        val threadName = Thread.currentThread().name
        val text = "${System.currentTimeMillis()} [$level] [$threadName] $tag: $message"
        DiagnosticLog.append("[$level] [$threadName] $tag: $message")
        synchronized(ringBuffer) {
            if (ringBuffer.size >= MAX_LOG_LINES) {
                ringBuffer.removeFirst()
            }
            ringBuffer.addLast(text)
            if (throwable != null) {
                val stack = throwable.stackTraceToString().lineSequence().take(5).joinToString("\n")
                if (ringBuffer.size >= MAX_LOG_LINES) ringBuffer.removeFirst()
                ringBuffer.addLast("${System.currentTimeMillis()} [E] [$threadName] $tag: ${throwable.javaClass.simpleName}: $stack")
            }
        }
    }
}
