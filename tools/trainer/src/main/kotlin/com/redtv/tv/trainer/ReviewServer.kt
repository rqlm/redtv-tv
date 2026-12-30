package com.redtv.tv.trainer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor

/**
 * 把守卫与会话粘起来的一层：只取头、判权限、按结论发状态码，业务一条不在这层。
 *
 * HTTP 仍在监听线程串行处理。仅重训在独立线程运行，期间禁止裁决、拉回与退出。
 * 工作线程只读本轮快照，状态查询不读取可能正被改写的工件。
 */
internal class ReviewServer(
    private val session: ReviewSession,
    private val port: Int = RequestGuard.PORT,
    val bootstrap: String = RequestGuard.newToken(),
    private val onQuit: () -> Unit = {},
    private val executor: Executor = Executor { Thread(it, "review-retrain").start() },
    private val retrain: ((Retrain.Progress) -> Retrain.Result)? = null
) {

    private val guard = RequestGuard(bootstrap, port)
    private var server: HttpServer? = null
    // 单线程处理。每次渲染发出一次性页面编号，刷新、换判由、拉回同一张卡也都会换号。
    private var revision = 0L
    private var displayed: ReviewSession.CardView? = null

    internal data class Reply(val code: Int, val body: String, val canCancel: Boolean = false)
    private data class Job(
        val view: Long,
        val progress: Retrain.Progress,
        val result: CompletableFuture<Retrain.Result>
    ) {
        fun pending(): Reply {
            val phase = progress.phase
            return Reply(202, phase.label, phase == Retrain.Phase.PREPARING)
        }
    }

    private var active: Job? = null
    // 只保留最近一次终态。重查复用原响应，不再次 render 换号，也不恢复旧页的写入资格。
    private data class Completed(val view: Long, val reply: Reply)
    private var completed: Completed? = null

    internal fun startRetrain(view: Long?): Reply {
        val run = retrain ?: return Reply(409, "本窗口没有重训任务")
        if (active != null || displayed == null || view != revision) {
            return Reply(409, "页面已更新，请刷新核对本轮进度")
        }
        val p = session.panel()
        if (!p.retrainReady) {
            return Reply(200, render(Outcome.Failed(
                "请先裁完再重训。存疑 ${p.suspects}、未裁 ${p.unruled}、清退欠账 ${p.debt}、队列 ${p.queueLeft}"
            )))
        }
        val progress = Retrain.Progress()
        val future = CompletableFuture.supplyAsync({ run(progress) }, executor)
        val job = Job(view, progress, future)
        completed = null
        active = job
        displayed = null
        return job.pending()
    }

    internal fun retrainStatus(view: Long?, cancel: Boolean = false): Reply {
        val job = active
        if (job == null && !cancel) {
            completed?.takeIf { it.view == view }?.let { return it.reply }
        }
        if (job == null || job.view != view) return Reply(409, "本页任务已结束或已更新，请刷新核对")
        if (cancel && !job.result.isDone) job.progress.cancel()
        if (!job.result.isDone) return job.pending()
        val body = when {
            job.progress.phase == Retrain.Phase.CANCELLED ->
                render(Outcome.Notice("已取消准备，未启动重训。"))
            job.result.isCompletedExceptionally ->
                render(Outcome.Failed("任务中断。请核对日志和盘上工件，确认后重试「重训 + 回测」。"))
            else -> render(null, job.result.join())
        }
        val reply = Reply(200, body)
        completed = Completed(job.view, reply)
        active = null
        return reply
    }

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
        val path = ex.requestURI.path
        val reading = path == "/" || path == "/search" || path == "/retrain/status"
        if (ex.requestMethod != (if (reading) "GET" else "POST")) {
            return respond(ex, 405, "请求方式不支持")
        }
        val job = active
        if (job != null && path in setOf("/act", "/pull", "/quit")) {
            return respond(ex, 409, "重训任务尚未结束，请先核对进度")
        }
        fun form() = ex.requestBody.readBytes().toString(Charsets.UTF_8)
        when (path) {
            "/" -> respond(ex, 200, if (job == null) render(null) else ReviewPage.running(job.view))
            "/act", "/pull" -> respond(ex, 200, render(submit(path, form())))
            "/search" -> respond(ex, 200, renderSearch(ex.requestURI))
            "/retrain", "/retrain/status", "/retrain/cancel" -> {
                val params = if (reading) ex.requestURI.rawQuery else form()
                val view = queryParam(params, "view")?.toLongOrNull()
                val reply = if (path == "/retrain") startRetrain(view)
                    else retrainStatus(view, cancel = path == "/retrain/cancel")
                if (reply.canCancel) ex.responseHeaders.add("X-Can-Cancel", "yes")
                respond(ex, reply.code, reply.body)
            }
            "/quit" -> {
                guard.drop(sessionToken)
                respond(ex, 200, "<h1>本轮窗口已关闭</h1>")
                onQuit()
            }
            else -> respond(ex, 404, "<h1>404</h1>")
        }
    }

    internal fun submit(path: String, form: String): Outcome {
        val view = displayed
        if (view == null || queryParam(form, "view")?.toLongOrNull() != revision) {
            return Outcome.Failed("页面已更新，请核对当前卡片和判由后再操作")
        }
        val key = decodeQuery(queryParam(form, "key")) ?: return Outcome.Failed("缺少 key 参数")
        completed = null
        displayed = null
        return session.submit(view, key, pull = path == "/pull")
    }

    internal fun render(out: Outcome?, result: Retrain.Result? = null): String {
        val card = session.current()
        val confirm = session.pendingConfirmText(card)
        displayed = session.viewOf(card)
        revision++
        val error = (out as? Outcome.Failed)?.text
        val notice = (out as? Outcome.Notice)?.text ?: (out as? Outcome.Advanced)?.warn
        val body = buildString {
            append("<div hidden data-view=\"$revision\"></div>")
            val panel = session.panel()
            append(ReviewPage.panel(panel, canRetrain = retrain != null))
            if (result != null) {
                append(Retrain.html(result))
                append(session.backtest().html())
            }
            panel.tableWarning?.let { append("<div class=\"err\">").append(ReviewPage.esc(it)).append("</div>") }
            if (card == null) {
                // 队列排空的那一次响应同样要说话：最后一条清退的实话/报错不能只因为没卡片就消失
                if (error != null) append("<div class=\"err\">").append(ReviewPage.esc(error)).append("</div>")
                if (notice != null) append("<div class=\"notice\">").append(ReviewPage.esc(notice)).append("</div>")
                val hint = when {
                    panel.deferred.isNotEmpty() -> "还有暂存条目，点「继续处理」逐条找回，也可按题名搜索。"
                    panel.clear -> "当前裁决与保留的旧词表回测一致，可结束本轮。"
                    panel.retrainReady && retrain == null -> "本窗口未启用重训，尚不能确认回测通过。"
                    panel.retrainReady -> "请点「重训 + 回测」，四道门槛通过后再收工。"
                    else -> "本轮尚未清零，可按题名搜索并核对裁决。"
                }
                append("<div class=\"card\"><h2>队列已空</h2><p>$hint</p>" +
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
    internal fun renderSearch(uri: java.net.URI): String {
        val q = decodeQuery(queryParam(uri.rawQuery, "q")).orEmpty().trim()
        if (q.isEmpty()) return "<p>输入题名片段后回车</p>"
        val hits = session.search(q)
        if (hits.isEmpty()) return "<p>没有命中 [${ReviewPage.esc(q)}]</p>"
        return ReviewPage.searchHits(hits)
    }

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
        ex.responseHeaders.add("Cache-Control", "no-store")
        ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        ex.responseHeaders.add("Content-Security-Policy", ReviewPage.CSP)
        ex.responseHeaders.add("X-Frame-Options", "DENY")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
