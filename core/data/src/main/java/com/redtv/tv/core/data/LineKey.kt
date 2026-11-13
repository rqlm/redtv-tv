package com.redtv.tv.core.data

/**
 * 播放线路标识：`sourceSiteId#lineName`。
 *
 * 这个字符串会持久化进 tb_watch_progress.line_key（记住上次播放的线路），格式一改老设备的续播选线就失效，
 * 所以拼与解必须只走这里：此前详情页用 `lineName ?: "line$siteId"` 兜底、播放请求直接字符串插值，
 * 同一批 NULL 线路名在两处会产出两个不同的 key，选中它就必然"无可用线路"。
 *
 * NULL 线路名统一编码为空段（`5#`），解析回来仍是 null，与 tb_play_line 的 NULL 语义对齐；
 * 界面上要显示名字时由调用方自己兜底（`line$siteId`），不进 key。
 */
object LineKey {

    private const val SEP = "#"

    fun format(siteId: Long, lineName: String?): String = "$siteId$SEP${lineName.orEmpty()}"

    /** 解析失败（缺分隔符、siteId 非数字）返回 null，调用方按"未指定线路"处理 */
    fun parse(lineKey: String): Pair<Long, String?>? {
        val parts = lineKey.split(SEP, limit = 2)
        if (parts.size != 2) return null
        val siteId = parts[0].toLongOrNull() ?: return null
        // "null" 是旧版插值写进设备库的遗留形态，一并还原成 NULL
        val lineName = parts[1].takeIf { it.isNotBlank() && it != "null" }
        return siteId to lineName
    }

    /** 线路行的 key 是否等于给定 key（NULL 线路名也能正确比对） */
    fun matches(lineKey: String, siteId: Long, lineName: String?): Boolean =
        lineKey == format(siteId, lineName)
}
