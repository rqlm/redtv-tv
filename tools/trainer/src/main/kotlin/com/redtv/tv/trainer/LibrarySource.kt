package com.redtv.tv.trainer

import com.redtv.tv.core.common.VideoNormalizer
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

data class DeviceLibrary(
    val dir: File,
    val db: File,
    val wal: File?,
    val serial: String,
    val liveCount: Int,
    val rows: List<VideoRow>
)

/**
 * 设备库取回（spec §6.2 / D4）。**每次 review 强制拉一次**：拉不到就抛，
 * 绝不退回上一次拉回的副本或 asset 库——那会让"新采的没进设备"这种事实被静默掩盖。
 *
 * 用 root `adb exec-out su -c "base64 …"` 而不是 `adb pull`：pull 走的是 shell 用户，
 * 对 /data/data 没读权限；走 base64 是因为 Windows 上 exec-out 仍会按文本转 CRLF
 * （实测 80MB 库多出 80 万字节，sqlite3 当场报 malformed），ASCII 通道才不会被动过。
 */
object LibrarySource {

    private const val DB_NAME = "redtv.db"

    internal data class Exec(val code: Int, val out: String, val err: String)

    internal fun exec(cmd: List<String>): Exec {
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(false)
        val p = pb.start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        val err = p.errorStream.readBytes().toString(Charsets.UTF_8)
        val code = p.waitFor()
        return Exec(code, out, err)
    }

    internal fun execBytes(cmd: List<String>): Pair<Int, ByteArray> {
        val p = ProcessBuilder(cmd).start()
        val bytes = p.inputStream.readBytes()
        p.errorStream.readBytes()
        return p.waitFor() to bytes
    }

    private fun forceStop(adb: String, serial: String, exec: (List<String>) -> Exec) {
        val e = exec(listOf(adb, "-s", serial, "shell", "am", "force-stop", ReviewPreflight.PACKAGE))
        require(e.code == 0) { "am force-stop 失败（rc=${e.code}）：${e.err.trim()}" }
    }

    /** LAN 序列号带冒号（`10.10.1.188:5555`），原样拼进目录名时 mkdirs 静默失败，写库才炸 */
    internal fun dirName(serial: String, ts: Long): String =
        "$serial-$ts".replace(Regex("[^A-Za-z0-9._-]"), "_")

    /**
     * adb 在 Windows 上会把 exec-out 的原始字节按文本转成 CRLF（80MB 库实测多出 80 万字节，
     * integrity_check 直接 malformed）。base64 让通道只剩 ASCII，MIME 解码器顺手丢掉 CR/LF。
     */
    internal fun decodePulledBase64(raw: ByteArray): ByteArray =
        java.util.Base64.getMimeDecoder().decode(raw)

    internal fun pull(
        adb: String,
        serial: String,
        outRoot: File,
        exec: (List<String>) -> Exec = ::exec,
        execBytes: (List<String>) -> Pair<Int, ByteArray> = ::execBytes
    ): DeviceLibrary {
        require(ReviewPreflight.allowed(serial)) { "禁止访问该设备" }
        forceStop(adb, serial, exec)
        val dir = File(outRoot, dirName(serial, System.currentTimeMillis())).apply { mkdirs() }
        val db = File(dir, DB_NAME)
        val (code, bytes) = execBytes(
            listOf(adb, "-s", serial, "exec-out", "su", "-c", "base64 ${ReviewPreflight.DB_PATH}")
        )
        require(code == 0 && bytes.isNotEmpty()) {
            "拉设备库失败（rc=$code，${bytes.size} 字节）：$serial 上读不到 ${ReviewPreflight.DB_PATH}。" +
                "宁可退出，也不用旧库或 asset 库顶数"
        }
        db.writeBytes(decodePulledBase64(bytes))
        val ls = exec(listOf(adb, "-s", serial, "shell", "ls", ReviewPreflight.DB_DIR))
        val wal: File?
        require(ls.code == 0) { "无法确认目标设备的 WAL 状态，已停止读取，请检查连接后重试" }
        if (ls.out.lineSequence().any { it.trim() == "$DB_NAME-wal" }) {
            val (wc, wbytes) = execBytes(
                listOf(adb, "-s", serial, "exec-out", "su", "-c", "base64 ${ReviewPreflight.DB_DIR}/$DB_NAME-wal")
            )
            require(wc == 0 && wbytes.isNotEmpty()) { "拉 WAL 失败：库有活动事务，缺 WAL 的读出的不是最新数" }
            wal = File(dir, "$DB_NAME-wal").apply { writeBytes(decodePulledBase64(wbytes)) }
        } else {
            wal = null
        }
        val live = verifyAndCount(db)
        return DeviceLibrary(dir, db, wal, serial, live, readRows(db))
    }

    /** sqlite-jdbc 的 URL 只认正斜杠；Windows 的反斜杠路径会静默连上一个错库 */
    fun connect(file: File): Connection =
        DriverManager.getConnection("jdbc:sqlite:" + file.path.replace('\\', '/'))

    fun verifyAndCount(file: File): Int = connect(file).use { c ->
        c.createStatement().use { s ->
            s.executeQuery("PRAGMA integrity_check").let { rs ->
                rs.next()
                val verdict = rs.getString(1)
                require(verdict == "ok") { "拉回的库 integrity_check=$verdict：不是可用库" }
            }
        }
        c.createStatement().use { s ->
            s.executeQuery("SELECT COUNT(*) FROM tb_video WHERE deleted = 0 AND status = 1").let { rs ->
                rs.next()
                val n = rs.getInt(1)
                require(n > 0) { "拉回的库活条目 0 条：多半是设备刚装完还没铺预置库" }
                n
            }
        }
    }

    fun readRows(file: File): List<VideoRow> = connect(file).use { c ->
        c.createStatement().use { s ->
            s.executeQuery(
                "SELECT v.id, v.title, v.year, v.category, v.type_name, v.description, v.create_time," +
                    " v.deleted, v.status, IFNULL(sn.name, ''), " +
                    "(SELECT COUNT(DISTINCT l.episode_index) FROM tb_play_line l" +
                    "  WHERE l.video_id = v.id AND l.deleted = 0), " +
                    "(SELECT COUNT(DISTINCT l.line_name) FROM tb_play_line l" +
                    "  WHERE l.video_id = v.id AND l.deleted = 0) " +
                    "FROM tb_video v LEFT JOIN tb_source_site sn ON sn.id = v.source_site_id " +
                    "ORDER BY v.id"
            ).let { rs ->
                val out = ArrayList<VideoRow>()
                while (rs.next()) {
                    out.add(
                        VideoRow(
                            id = rs.getLong(1).toString(),
                            title = rs.getString(2) ?: "",
                            year = VideoNormalizer.cleanYear(rs.getString(3) ?: ""),
                            category = rs.getString(4) ?: "",
                            typeName = rs.getString(5) ?: "",
                            description = rs.getString(6) ?: "",
                            createTime = rs.getLong(7),
                            live = rs.getInt(8) == 0 && rs.getInt(9) == 1,
                            sourceName = rs.getString(10) ?: "",
                            episodeCount = rs.getInt(11),
                            lineCount = rs.getInt(12),
                            fromDevice = false
                        )
                    )
                }
                out
            }
        }
    }

    /**
     * 设备优先合并：asset 行统一打 `asset:` 前缀（台账里那两个 id 字段才有唯一含义），
     * 同名同年（按折叠键）以设备行为准——设备才是用户真正在看的那份库。
     */
    fun merge(device: List<VideoRow>, asset: List<VideoRow>): List<VideoRow> {
        val byKey = LinkedHashMap<String, VideoRow>()
        for (r in asset.filter { it.live }) byKey[r.key] = r.copy(id = "asset:${r.id}", fromDevice = false)
        for (r in device.filter { it.live }) byKey[r.key] = r.copy(fromDevice = true)
        return byKey.values.toList()
    }
}
