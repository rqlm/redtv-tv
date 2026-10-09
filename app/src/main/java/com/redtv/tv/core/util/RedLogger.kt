package com.redtv.tv.core.util

import android.util.Log
import com.redtv.tv.BuildConfig
import java.util.ArrayDeque

object RedLogger {
    private const val TAG_PREFIX = "redtv"
    private const val MAX_LOG_LINES = 200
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

    fun snapshot(limit: Int = 100): List<String> = synchronized(ringBuffer) {
        val size = minOf(limit, ringBuffer.size)
        ringBuffer.toList().takeLast(size)
    }

    fun snapshotText(limit: Int = 100): String = snapshot(limit).joinToString(separator = "\n")

    fun clear() {
        synchronized(ringBuffer) {
            ringBuffer.clear()
        }
    }

    private fun record(level: String, tag: String, message: String, throwable: Throwable?) {
        val threadName = Thread.currentThread().name
        val text = "${System.currentTimeMillis()} [$level] [$threadName] $tag: $message"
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
