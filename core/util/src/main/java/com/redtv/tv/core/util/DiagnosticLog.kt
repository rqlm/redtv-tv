package com.redtv.tv.core.util

import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 诊断日志落盘（2026-12-18 诊断增强）：把 [RedLogger] 的日志同步写进应用私有目录，
 * 按大小轮转（`diagnostics.log` → `.1`），避免 TV 端出问题时只能靠 adb logcat。
 *
 * 设计边界：
 * - 未 [init] 时所有写入都是空操作（JVM 单测、工具进程不受影响）；
 * - 写入失败静默吞掉——日志落盘失败绝不能反过来把 App 弄崩；
 * - 每行在落盘前过 [LogSafe.message] 收口，与快照导出口径一致（不落明文 URL/query）。
 */
object DiagnosticLog {

    private const val FILE_NAME = "diagnostics.log"
    private const val MAX_BYTES = 256L * 1024
    private val STAMP = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    @Volatile
    private var dir: File? = null

    private val lock = Any()

    /** 由 RedtvApp.onCreate 调用一次；目录不存在会自动建 */
    fun init(directory: File) {
        runCatching {
            if (!directory.exists()) directory.mkdirs()
            dir = directory
        }
    }

    fun directory(): File? = dir

    internal fun append(line: String) {
        val target = dir ?: return
        val safe = LogSafe.message(line)
        synchronized(lock) {
            runCatching {
                val file = File(target, FILE_NAME)
                if (file.exists() && file.length() >= MAX_BYTES) {
                    val backup = File(target, "$FILE_NAME.1")
                    if (backup.exists()) backup.delete()
                    file.renameTo(backup)
                }
                FileOutputStream(file, true).use { out ->
                    out.write(("${STAMP.format(Date())} $safe\n").toByteArray(Charsets.UTF_8))
                }
            }
        }
    }
}

/**
 * 崩溃现场记录（2026-12-18 诊断增强）：未捕获异常时把线程、异常栈与最近日志快照
 * 写进私有目录 `crash-<时间戳>.log`（只留最近 [MAX_CRASH_FILES] 份），随后交还给原处理器。
 *
 * TV 端没有崩溃上报服务，现场唯一证据是用户报来的几行栈；有了这份落盘，
 * 下次进"关于"页就能直接看到最近一次崩溃的首行摘要，不必再让用户复现或接 adb。
 */
object CrashRecorder {

    private const val MAX_CRASH_FILES = 5
    private const val PREFIX = "crash-"
    private val FILE_STAMP = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private val LINE_STAMP = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun install(directory: File) {
        runCatching {
            if (!directory.exists()) directory.mkdirs()
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching { write(directory, thread, throwable) }
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    internal fun write(directory: File, thread: Thread, throwable: Throwable) {
        val file = File(directory, "$PREFIX${FILE_STAMP.format(Date())}.log")
        val text = buildString {
            appendLine("time=${LINE_STAMP.format(Date())}")
            appendLine("thread=${thread.name}")
            appendLine("exception=${throwable.javaClass.name}: ${throwable.message}")
            appendLine("stack:")
            appendLine(throwable.stackTraceToString())
            appendLine("--- recent logs ---")
            appendLine(RedLogger.snapshotText(80))
        }
        file.writeText(text, Charsets.UTF_8)
        prune(directory)
    }

    private fun prune(directory: File) {
        val crashes = directory.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) }
            ?.sortedByDescending { it.name } ?: return
        crashes.drop(MAX_CRASH_FILES).forEach { it.delete() }
    }

    /** 「关于」页展示用：最近一份崩溃文件的首行摘要（异常类型+消息），没有则 null */
    fun latestSummary(directory: File): String? {
        val latest = directory.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) }
            ?.sortedByDescending { it.name }?.firstOrNull() ?: return null
        return runCatching {
            val lines = latest.readLines(Charsets.UTF_8)
            val exception = lines.firstOrNull { it.startsWith("exception=") }?.removePrefix("exception=")
            val time = lines.firstOrNull { it.startsWith("time=") }?.removePrefix("time=")
            listOfNotNull(time, exception).joinToString(" · ").ifBlank { latest.name }
        }.getOrNull() ?: latest.name
    }
}
