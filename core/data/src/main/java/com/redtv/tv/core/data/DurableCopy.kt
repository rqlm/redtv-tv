package com.redtv.tv.core.data

import java.io.File
import java.io.FileOutputStream

/**
 * 备份与暂存共用的落盘复制：写完、flush、sync，最后按长度复核。
 *
 * 这台机器要防的是拔 U 盘和断电。`File.copyTo` 把字节交给页缓存就返回，
 * 断电后留下的是一份长度对得上、内容却缺尾巴的文件——比没有备份更危险。
 * `sync` 做成参数只为 JVM 单测能观察到"它确实在写完之后被调用"，生产恒走默认值。
 */
internal object DurableCopy {

    fun copy(source: File, dest: File, sync: (FileOutputStream) -> Unit = { it.fd.sync() }) {
        try {
            source.inputStream().use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output, BUFFER_SIZE)
                    output.flush()
                    sync(output)
                }
            }
            if (dest.length() != source.length()) {
                error("副本字节数对不上：${dest.length()} ≠ ${source.length()}")
            }
        } catch (e: Throwable) {
            // 半份副本顶着可信的文件名，比没有副本更坏；调用方要做的是整单失败
            runCatching { dest.delete() }
            throw e
        }
    }

    private const val BUFFER_SIZE = 64 * 1024
}
