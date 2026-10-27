package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestGuardTest {

    private val bootstrap = "b07f1c2a3d4e5f60"
    private fun guard() = RequestGuard(bootstrap)
    private fun cookie(token: String?) = if (token == null) null else "${RequestGuard.COOKIE_NAME}=$token"

    @Test
    fun `bootstrap 首次合法 GET 换会话票据并立即失效`() {
        val g = guard()
        val first = g.check("GET", "127.0.0.1:8777", null, null, bootstrap)
        assertEquals(RequestGuard.Outcome.GRANT_COOKIE, first.outcome)
        val token = first.session
        assertTrue(token != null && token.isNotBlank())
        // 重放同一个 bootstrap token：拒绝，不再发第二张票据
        val replay = g.check("GET", "127.0.0.1:8777", null, null, bootstrap)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, replay.outcome)
        assertNotEquals(token, replay.session)
        // 换来的票据可用
        assertEquals(RequestGuard.Outcome.SERVE, g.check("GET", "127.0.0.1:8777", null, cookie(token), null).outcome)
    }

    @Test
    fun `无 cookie 的普通请求一律 403`() {
        val c = guard().check("GET", "127.0.0.1:8777", null, null, null)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, c.outcome)
        assertTrue(c.reason.isNotBlank())
    }

    @Test
    fun `错 Host 拒绝包括端口不对与外部域名`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        listOf("localhost:8777", "127.0.0.1:8778", "evil.example.com", "127.0.0.1").forEach { bad ->
            assertEquals("$bad 必须被拒", RequestGuard.Outcome.FORBIDDEN, g.check("GET", bad, null, cookie(token), null).outcome)
        }
    }

    @Test
    fun `带 Origin 时必须等于本机窗口地址不带时放行`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        assertEquals(
            RequestGuard.Outcome.FORBIDDEN,
            g.check("POST", "127.0.0.1:8777", "http://evil.example.com", cookie(token), null).outcome
        )
        assertEquals(
            RequestGuard.Outcome.SERVE,
            g.check("POST", "127.0.0.1:8777", "http://127.0.0.1:8777", cookie(token), null).outcome
        )
        // 浏览器不总是发 Origin（同一地址栏导航、部分内嵌 WebView），不能因为它缺失就拒
        assertEquals(RequestGuard.Outcome.SERVE, g.check("POST", "127.0.0.1:8777", null, cookie(token), null).outcome)
    }

    @Test
    fun `伪造与未知票据不能用`() {
        val g = guard()
        val real = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        assertNotEquals(real, g.check("GET", "127.0.0.1:8777", null, cookie("deadbeef"), null).session)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, cookie("deadbeef"), null).outcome)
        assertEquals(RequestGuard.Outcome.SERVE, g.check("GET", "127.0.0.1:8777", null, cookie(real), null).outcome)
    }

    @Test
    fun `票据只在 cookie 的 name 对得上时才算`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session
        assertNull(RequestGuard.parseCookie("other=$token", RequestGuard.COOKIE_NAME))
        assertEquals(token, RequestGuard.parseCookie("a=1; ${RequestGuard.COOKIE_NAME}=$token; b=2", RequestGuard.COOKIE_NAME))
    }

    @Test
    fun `票据够长且两次不同`() {
        val a = RequestGuard.newToken()
        assertTrue("十六进制票据至少 32 位：短了可被穷举", a.length >= 32)
        assertTrue(a.matches(Regex("^[0-9a-f]+$")))
        assertNotEquals(a, RequestGuard.newToken())
    }

    @Test
    fun `drop 之后票据立刻失效`() {
        val g = guard()
        val token = g.check("GET", "127.0.0.1:8777", null, null, bootstrap).session!!
        g.drop(token)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, cookie(token), null).outcome)
    }

    @Test
    fun `bootstrap 为空串也不能放行`() {
        val g = guard()
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, null, "").outcome)
        assertEquals(RequestGuard.Outcome.FORBIDDEN, g.check("GET", "127.0.0.1:8777", null, null, null).outcome)
    }
}
