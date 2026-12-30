package com.redtv.tv.trainer

/** 拉库前的预检（spec §6.1）。全部纯文本进出：把 adb 的输出当字符串喂进来，单测就能覆盖。 */
object ReviewPreflight {

    const val PACKAGE = "com.redtv.tv"
    const val DB_PATH = "/data/data/$PACKAGE/databases/redtv.db"
    const val DB_DIR = "/data/data/$PACKAGE/databases"

    fun parseLocalProperties(text: String): Map<String, String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
            .mapNotNull { line ->
                val eq = line.indexOf('=')
                if (eq <= 0) null else line.substring(0, eq).trim() to line.substring(eq + 1).unescapeJavaProps()
            }
            .toMap()

    /** java.util.Properties 的写法：`C\:\\sdk` —— 反斜杠是转义符，值里要还原一次 */
    private fun String.unescapeJavaProps(): String {
        val sb = StringBuilder(length)
        var i = 0
        while (i < length) {
            val c = this[i]
            if (c == '\\' && i + 1 < length) { sb.append(this[i + 1]); i += 2 } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    fun adbCandidatePath(sdkDir: String?, isWindows: Boolean): String {
        // 没有 sdk.dir 就交给 PATH：Windows 的 CreateProcess 会自动补 .exe
        if (sdkDir.isNullOrBlank()) return "adb"
        val sep = if (isWindows) '\\' else '/'
        val exe = if (isWindows) "adb.exe" else "adb"
        return "$sdkDir${sep}platform-tools$sep$exe"
    }

    /**
     * adb 的连接状态词。正常的 line 是 `serial\tdevice`；状态词跑进 serial 列（`offline:1234`）时
     * 那不是设备名，`adb -s` 也点不动它，宁可当成"没这台设备"。
     */
    private val STATE_WORDS = setOf(
        "offline", "unauthorized", "authorizing", "connecting", "unknown",
        "bootloader", "recovery", "sideload", "rescue", "host"
    )

    fun serials(text: String): List<String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.endsWith("\tdevice") }
            .map { it.substringBefore('\t') }
            .filter { it.isNotBlank() && it.none(Char::isWhitespace) && !it.startsWith('-') }
            .filter { it.substringBefore(':').lowercase() !in STATE_WORDS }
            .toList()

    fun hasRoot(text: String?): Boolean =
        text != null && Regex("""(?m)^uid=0(?:\(|\s|$)""").containsMatchIn(text)

    fun hasPackage(text: String?): Boolean = text?.lineSequence()?.any { it.startsWith("package:/") } == true

    internal fun allowed(serial: String): Boolean =
        serial.isNotBlank() && serial.none(Char::isWhitespace) && !serial.startsWith('-') &&
            serial.lowercase() !in setOf("127.0.0.1:5555", "localhost:5555", "[::1]:5555")

    internal data class Check(val serial: String?, val problems: List<String> = emptyList())

    private fun blocked(reason: String) = Check(null, listOf(reason))

    /** 只读主机设备表。多台即使只剩一个允许的目标，仍遵守必须显式点名的约束。 */
    private fun select(devicesText: String, envSerial: String?): Check {
        val found = serials(devicesText)
        val named = envSerial?.takeIf { it.isNotBlank() }
        return when {
            named != null && !allowed(named) -> blocked("禁止访问指定设备，请检查 ANDROID_SERIAL")
            found.isEmpty() -> blocked("没有处于 device 状态的设备，请先启动目标设备")
            named == null && found.size > 1 -> blocked("有 ${found.size} 台设备，请用 ANDROID_SERIAL 指定目标")
            named != null && found.count { it == named } != 1 ->
                blocked("ANDROID_SERIAL=$named 没有唯一对应的在线设备")
            else -> {
                val serial = named ?: found.single()
                if (allowed(serial)) Check(serial) else blocked("禁止访问该设备，请连接合规的目标设备")
            }
        }
    }

    private fun issues(serial: String, suIdText: String?, pmPathText: String?) = buildList {
        if (!hasRoot(suIdText)) add("$serial 没有 root，无法读取片库")
        if (!hasPackage(pmPathText)) add("$serial 上没有 $PACKAGE，请确认已安装并打开过应用")
    }

    fun assess(devicesText: String, suIdText: String?, pmPathText: String?, envSerial: String? = null): List<String> {
        val selection = select(devicesText, envSerial)
        val serial = selection.serial ?: return selection.problems
        return issues(serial, suIdText, pmPathText)
    }

    /** 在所有 shell 操作之前选定唯一目标。任何命令失败都不允许使用残留输出或重新选机。 */
    internal fun check(
        adb: String,
        envSerial: String?,
        exec: (List<String>) -> LibrarySource.Exec
    ): Check {
        val devices = exec(listOf(adb, "devices"))
        if (devices.code != 0) return blocked("读取设备表失败，请检查连接后重试")
        val selection = select(devices.out, envSerial)
        val serial = selection.serial ?: return selection
        val shell = listOf(adb, "-s", serial, "shell")
        val su = exec(shell + listOf("su", "-c", "id"))
        if (su.code != 0) return blocked("无法确认 $serial 的 root 权限，请检查连接和授权")
        val pm = exec(shell + listOf("pm", "path", PACKAGE))
        if (pm.code != 0) return blocked("无法确认 $serial 上的 $PACKAGE，请检查连接和安装状态")
        val problems = issues(serial, su.out, pm.out)
        return if (problems.isEmpty()) selection else Check(null, problems)
    }
}
