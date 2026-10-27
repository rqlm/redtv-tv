package com.redtv.tv.trainer

import java.security.SecureRandom

/**
 * 本机窗口的访问判定（spec §8.1）。
 *
 * 抽成独立类只为一件事：四条拒绝路径能在 JVM 里逐条测。`HttpServer` 那层只做"取头、调这里、按结论发状态码"，
 * 一旦判定逻辑长在 handler 里，"去掉 token 校验"这种变异就没人能测到。
 *
 * 只绑 127.0.0.1 不等于安全：本机任意进程、浏览器里的任意页面（DNS rebinding / 用户点了外部链接里的
 * `http://127.0.0.1:8777/act`）都可能打过来，所以 Host、Origin、会话 cookie 三样都得校验。
 * Origin 只在浏览器真发的时候校验——同一地址栏导航不发 Origin，硬要求它会把正常用法挡掉。
 */
class RequestGuard(initialBootstrap: String, private val port: Int = PORT) {

    enum class Outcome { SERVE, GRANT_COOKIE, FORBIDDEN }

    data class Check(val outcome: Outcome, val session: String? = null, val reason: String = "")

    private var bootstrap: String? = initialBootstrap.ifBlank { null }
    private val sessions = HashSet<String>()

    fun check(
        method: String,
        host: String?,
        origin: String?,
        cookieHeader: String?,
        queryToken: String?
    ): Check {
        if (host?.trim() != hostValue(port)) {
            return Check(Outcome.FORBIDDEN, reason = "Host 必须是 ${hostValue(port)}，收到 [$host]")
        }
        if (origin != null && origin.trim() != originValue(port)) {
            return Check(Outcome.FORBIDDEN, reason = "Origin 不是本机窗口，收到 [$origin]")
        }
        val session = parseCookie(cookieHeader)
        if (session != null && session in sessions) return Check(Outcome.SERVE, session = session)
        val boot = bootstrap
        if (method.equals("GET", ignoreCase = true) && boot != null && queryToken == boot) {
            bootstrap = null
            val fresh = newToken()
            sessions += fresh
            return Check(Outcome.GRANT_COOKIE, session = fresh)
        }
        return Check(
            Outcome.FORBIDDEN,
            reason = if (session != null) "会话票据不在册（服务重启过要重新点终端里那条链接）"
            else "缺会话 cookie：请用终端里打印的那条带 ?t= 的地址打开"
        )
    }

    fun drop(session: String) {
        sessions.remove(session)
    }

    companion object {

        const val PORT = 8777
        const val COOKIE_NAME = "redtv_review"

        /** 端口是常量还要跟着构造参数走：换端口时 Host 判定不能还钉着 8777 */
        fun hostValue(port: Int = PORT) = "127.0.0.1:$port"

        fun originValue(port: Int = PORT) = "http://127.0.0.1:$port"

        fun parseCookie(header: String?, name: String = COOKIE_NAME): String? =
            header?.split(';')?.asSequence()
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
                ?.takeIf { it.isNotBlank() }

        /** 32 位十六进制 = 128 bit：够用且不依赖任何新依赖 */
        fun newToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { String.format(java.util.Locale.US, "%02x", it) }
        }
    }
}
