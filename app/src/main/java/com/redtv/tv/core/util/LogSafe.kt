package com.redtv.tv.core.util

/**
 * 进日志的地址/文本脱敏。CMS 地址的查询串里常带 token、签名、时间戳，播放地址本身是
 * 带鉴权参数的 m3u8——整条打出去，抓一次 logcat 就等于拿到一份能直接用的播放凭证。
 * 排查采集问题时真正需要的是"哪个源、哪条线路"，那就是协议+主机+第一段路径。
 */
object LogSafe {

    /** 保留到第一段路径，查询串与片段一律丢弃 */
    fun url(raw: String?): String {
        if (raw.isNullOrBlank()) return "（空）"
        val bare = raw.substringBefore('?').substringBefore('#')
        val schemeSep = bare.indexOf("://")
        if (schemeSep < 0) return text(bare, 80)
        val scheme = bare.substring(0, schemeSep)
        val rest = bare.substring(schemeSep + 3)
        val host = rest.substringBefore('/')
        val path = rest.substringAfter('/', "")
        val firstSegment = path.substringBefore('/')
        return if (firstSegment.isEmpty()) "$scheme://$host"
        else "$scheme://$host/$firstSegment…(路径共 ${path.length} 字符)"
    }

    /** 异常消息可能整段是 URL 或响应片段，按上限截断 */
    fun text(raw: String?, max: Int = 200): String {
        if (raw.isNullOrEmpty()) return "（空）"
        return if (raw.length <= max) raw else raw.take(max) + "…(共 ${raw.length} 字符)"
    }

    /**
     * 异常消息专用：okhttp/自己写的异常都可能把整条请求地址抄进 message，而查询串里就是
     * token、签名、有效期。逐段扫一遍，命中地址的按 [url] 收口，其余原样保留——
     * "Connection reset"这种短句不该被打码打得读不出问题。
     */
    fun message(raw: String?): String {
        if (raw.isNullOrEmpty()) return "（空）"
        return URL_IN_TEXT.replace(raw) { match -> url(match.value) }
    }

    private val URL_IN_TEXT = Regex("""\b\w+://\S+""")
}
