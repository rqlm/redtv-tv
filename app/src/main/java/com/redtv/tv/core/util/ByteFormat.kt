package com.redtv.tv.core.util

import java.util.Locale

/**
 * 设置页「存储」的字节数文案。抽成纯函数是为了让单位边界能 JVM 单测，
 * 也顺手钉死 Locale.US——设备语言环境不该把小数点变成逗号后又被后面截断。
 */
object ByteFormat {

    private const val KB = 1024L
    private const val MB = KB * 1024
    private const val GB = MB * 1024

    /** 一位小数足够判断大小；正好是整数时不带小数点（"2 MB" 比 "2.0 MB" 好读） */
    fun human(bytes: Long): String {
        if (bytes < KB) return "${bytes.coerceAtLeast(0)} B"
        val (value, unit) = when {
            bytes < MB -> bytes.toDouble() / KB to "KB"
            bytes < GB -> bytes.toDouble() / MB to "MB"
            else -> bytes.toDouble() / GB to "GB"
        }
        val text = String.format(Locale.US, "%.1f", value)
        return (if (text.endsWith(".0")) text.dropLast(2) else text) + " $unit"
    }
}
