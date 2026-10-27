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
            .filter { it.substringBefore(':').lowercase() !in STATE_WORDS }
            .toList()

    fun hasRoot(text: String?): Boolean = text != null && text.contains("uid=0")

    fun hasPackage(text: String?): Boolean = text != null && text.contains("package:")

    /**
     * 返回拦条清单，空表＝放行。**一次把问题报全**：预检失败往往是"模拟器没开"这种一票多因，
     * 报一条就退会让人来回试。这里也不替用户挑设备——多台没点名就拦，`127.0.0.1:5555` 那台是外来的
     * `com.jiandian` 实例，绝不允许被自动选中。
     */
    fun assess(devicesText: String, suIdText: String?, pmPathText: String?, envSerial: String? = null): List<String> {
        val out = ArrayList<String>()
        val found = serials(devicesText)
        val named = envSerial?.takeIf { it.isNotBlank() }
        val picked: String? = when {
            found.isEmpty() -> { out.add("没有一台处于 device 状态的设备：先起雷电"); null }
            found.size > 1 && named == null -> {
                out.add("挂着 ${found.size} 台设备（${found.joinToString()}），请用 ANDROID_SERIAL 点名其一")
                null
            }
            named != null && named !in found -> {
                out.add("ANDROID_SERIAL=$named 不在设备表里（现有：${found.joinToString()}）")
                null
            }
            else -> named ?: found.first()
        }
        if (picked != null) {
            if (!hasRoot(suIdText)) out.add("$picked 没有 root（su -c id 里看不到 uid=0）：拉不到 /data/data 下的库")
            if (!hasPackage(pmPathText)) out.add("$picked 上没有 $PACKAGE：装好并开过一次再跑 review")
        }
        return out
    }
}
