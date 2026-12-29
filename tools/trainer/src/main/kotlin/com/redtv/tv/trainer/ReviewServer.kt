package com.redtv.tv.trainer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder

/**
 * 把守卫与会话粘起来的一层：只取头、判权限、按结论发状态码，业务一条不在这层。
 *
 * executor 留空（默认在监听线程上串行处理）：裁决会写 labels/asset/派生表三处，
 * 并发跑会出现两次改写同一份台账。单线程最贵的那点响应时间换的是"不会写坏文件"。
 */
internal class ReviewServer(
    private val session: ReviewSession,
    private val port: Int = RequestGuard.PORT,
    val bootstrap: String = RequestGuard.newToken(),
    private val onQuit: () -> Unit = {},
    private val retrain: (() -> Retrain.Result)? = null
) {

    private val guard = RequestGuard(bootstrap, port)
    private var server: HttpServer? = null

    fun start(): HttpServer {
        val s = try {
            HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
        } catch (e: Exception) {
            throw IllegalStateException(
                "端口 $port 打不开：多半已有一个 review 窗口在跑（这个端口同时充当单实例锁）。" +
                    "先关掉那个窗口再重来。原因：${e.message}"
            )
        }
        s.createContext("/") { ex -> handle(ex) }
        s.start()
        server = s
        return s
    }

    fun stop() {
        server?.stop(0)
        server = null
    }

    private fun handle(ex: HttpExchange) {
        try {
            val headers = ex.requestHeaders
            val check = guard.check(
                method = ex.requestMethod,
                host = headers.getFirst("Host"),
                origin = headers.getFirst("Origin"),
                cookieHeader = headers.getFirst("Cookie"),
                queryToken = queryParam(ex.requestURI.query, "t")
            )
            when (check.outcome) {
                RequestGuard.Outcome.GRANT_COOKIE -> {
                    ex.responseHeaders.add(
                        "Set-Cookie",
                        "${RequestGuard.COOKIE_NAME}=${check.session}; HttpOnly; SameSite=Strict; Path=/"
                    )
                    ex.responseHeaders.add("Location", "/")
                    ex.sendResponseHeaders(302, -1)
                }
                RequestGuard.Outcome.FORBIDDEN -> respond(ex, 403, "<h1>403</h1><p>${ReviewPage.esc(check.reason)}</p>")
                RequestGuard.Outcome.SERVE -> route(ex, check.session!!)
            }
        } catch (e: Exception) {
            respond(ex, 500, "<h1>500</h1><p>${ReviewPage.esc(e.message ?: e.toString())}</p>")
        } finally {
            ex.close()
        }
    }

    private fun route(ex: HttpExchange, sessionToken: String) {
        when (ex.requestURI.path) {
            "/" -> respond(ex, 200, render(null))
            "/act" -> {
                val key = if (ex.requestMethod == "POST") formParam(ex, "key") else null
                val out = when {
                    key == null -> Outcome.Failed("缺少 key 参数")
                    key == "Enter" -> session.confirm()
                    key == "Esc" -> session.esc()
                    else -> session.actKey(key)
                }
                respond(ex, 200, render(out))
            }
            "/pull" -> {
                val key = formParam(ex, "key") ?: ""
                respond(ex, 200, render(session.pullBack(key)))
            }
            "/search" -> respond(ex, 200, renderSearch(decodeQuery(queryParam(ex.requestURI.query, "q")) ?: ""))
            "/retrain" -> {
                val p = session.panel()
                val blocked = when {
                    retrain == null -> Outcome.Failed("这个窗口没接重训（启动时没建 gradle 缓存目录）")
                    !p.retrainReady -> Outcome.Failed(
                        "四条前置没满足：存疑 ${p.suspects}、未裁 ${p.unruled}、" +
                            "清退欠账 ${p.debt}、队列 ${p.queueLeft}——先裁完再重训"
                    )
                    else -> null
                }
                if (blocked != null) respond(ex, 200, render(blocked))
                else respond(ex, 200, render(null, retrain!!.invoke()))
            }
            "/quit" -> {
                guard.drop(sessionToken)
                respond(ex, 200, "<h1>本轮窗口已关闭</h1>")
                onQuit()
            }
            else -> respond(ex, 404, "<h1>404</h1>")
        }
    }

    internal fun render(out: Outcome?, result: Retrain.Result? = null): String {
        val card = session.current()
        val confirm = if (out is Outcome.NeedConfirm) out.text else session.pendingConfirmText()
        val error = (out as? Outcome.Failed)?.text
        val notice = (out as? Outcome.Notice)?.text ?: (out as? Outcome.Advanced)?.warn
        val body = buildString {
            append(ReviewPage.panel(session.panel()))
            if (result != null) {
                append(Retrain.html(result))
                append(session.backtest().html())
            }
            session.startupWarnings().forEach { append("<div class=\"err\">").append(ReviewPage.esc(it)).append("</div>") }
            if (card == null) {
                // 队列排空的那一次响应同样要说话：最后一条清退的实话/报错不能只因为没卡片就消失
                if (error != null) append("<div class=\"err\">").append(ReviewPage.esc(error)).append("</div>")
                if (notice != null) append("<div class=\"notice\">").append(ReviewPage.esc(notice)).append("</div>")
                append("<div class=\"card\"><h2>队列已空</h2><p>能收工就点「重训 + 回测」，欠账不为 0 先点「补齐欠账」。</p>" +
                    "<div class=\"keys\"><kbd>Q</kbd><span>结束本轮</span></div></div>")
            } else {
                append(ReviewPage.card(
                    c = card,
                    sameKey = session.sameKeyLinesOf(card),
                    ruledHint = session.ruledHintOf(card.row.key),
                    confirm = confirm,
                    error = error,
                    notice = notice
                ))
            }
        }
        return ReviewPage.page(body)
    }

    /**
     * 搜索框里的中文要先解码再查库：`queryParam` 拿到的是百分号编码原文，
     * 直接拿去 `contains` 永远零命中（显示还得另外转义）。
     *
     * 命中行的渲染在 `ReviewPage.searchHits`：键来自源站题名，不许进 JS 源码。
     */
    private fun renderSearch(rawQuery: String): String {
        val q = rawQuery.trim()
        if (q.isEmpty()) return "<p>输入题名片段后回车</p>"
        val hits = session.search(q)
        if (hits.isEmpty()) return "<p>没有命中 [${ReviewPage.esc(q)}]</p>"
        return ReviewPage.searchHits(hits)
    }

    private fun formParam(ex: HttpExchange, name: String): String? =
        decodeQuery(queryParam(ex.requestBody.readBytes().toString(Charsets.UTF_8), name))

    private fun decodeQuery(raw: String?): String? = raw?.let {
        try {
            URLDecoder.decode(it, "UTF-8")
        } catch (e: Exception) {
            it
        }
    }

    private fun queryParam(query: String?, name: String): String? =
        query?.split('&')?.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')

    private fun respond(ex: HttpExchange, status: Int, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        ex.responseHeaders.add("Content-Security-Policy", ReviewPage.CSP)
        ex.responseHeaders.add("X-Frame-Options", "DENY")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
