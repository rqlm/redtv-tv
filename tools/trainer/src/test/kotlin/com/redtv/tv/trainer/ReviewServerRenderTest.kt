package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `ReviewServer.render` 的映射层（spec §8.3/§8.4）。
 *
 * 会话把「要说的话」放进 outcome 与自己的状态里，能不能说给人听全在这一层接线。
 * 构造 `ReviewServer` 不调 `start()`，不占端口（8777 同时是单实例锁，测试不许点它）。
 */
class ReviewServerRenderTest {

    private val model = FilterModel.parse(
        "block_threshold=1.01\npos_count=1\nneg1_count=1\nneg2_count=0\nfeature_count=2\n" +
            FilterModel.WEIGHTS_MARKER + "\n总裁\t0.9\n将军\t0.8\n"
    )

    private fun video(id: String, title: String, year: String? = "2026") = VideoRow(
        id = id, title = title, year = year, category = "爱情", typeName = "",
        sourceName = "极速", description = "都市情感网剧，全 24 集。", episodeCount = 24, lineCount = 2,
        createTime = id.toLong(), live = true, fromDevice = true
    )

    private inner class Harness(
        rowsIn: List<VideoRow> = listOf(video("1", "总裁的替身新娘"), video("2", "血色长桥"))
    ) {
        var ledger = ""
        var table: String? = ReviewPurgeTable.derive(emptyList())
        var notInAsset = false

        val session = ReviewSession(
            scoring = Mod1Scoring(null, model),
            rows = rowsIn,
            evidence = EvidenceIndex(mapOf("真红军长" to setOf("2012")), setOf("真红军长")),
            writers = Writers(
                readLedger = { ledger },
                writeLedger = { ledger = it },
                readPurgeTable = { table },
                writePurgeTable = { table = it },
                purgeAsset = { _ -> if (notInAsset) PurgeOutcome.NotInAsset else PurgeOutcome.Purged }
            ),
            assetLiveKeys = { emptySet() },
            deviceLiveKeys = emptySet(),
            deviceKnownKeys = emptySet(),
            reviewGate = { ReviewGate.GREEN },
            now = { "2026-10-29T10:00" }
        )
    }

    @Test
    fun `稍后处理入口按暂存次序逐条拉回且不能重放页面`() {
        val h = Harness()
        val server = ReviewServer(h.session)
        repeat(4) {
            assertTrue(server.submit("/act", "key=Esc&view=${server.view()}") is Outcome.Advanced)
        }
        for ((index, title) in listOf("总裁的替身新娘", "血色长桥").withIndex()) {
            val html = server.render(null)
            assertTrue(html.contains("稍后处理 ${2 - index}"))
            assertFalse(html.contains("请点「重训"))
            val key = html.substringAfter("data-key=\"").substringBefore('"')
            assertEquals(mergeKey(title, "2026"), key)
            val form = "key=" + java.net.URLEncoder.encode(key, "UTF-8") +
                "&view=" + html.substringAfter("data-view=\"").substringBefore('"')
            assertTrue(server.submit("/pull", form) is Outcome.Advanced)
            assertTrue(server.submit("/pull", form) is Outcome.Failed)
            assertEquals(title, h.session.current()?.row?.title)
            assertEquals(2 - index, h.session.panel().unruled)
            assertTrue(server.submit("/act", "key=1&view=${server.view()}") is Outcome.Advanced)
        }
        assertTrue(h.session.panel().clear)
        assertFalse(server.render(null).contains("data-key=\""))
    }

    @Test
    fun `搜索只为当前队列外的条目提供拉回入口`() {
        val session = Harness(listOf(video("1", "桥<&"))).session
        fun hits() = ReviewPage.searchHits(session.search("桥"))
        assertFalse(hits().contains("data-key="))
        repeat(2) { session.esc() }
        assertTrue(hits().contains("data-key="))
        val html = ReviewServer(session).render(null)
        assertFalse(html.contains("桥<&"))
        assertTrue(html.contains("桥&lt;&amp;"))
    }

    @Test
    fun `呈现后派生表多出旧清退行时服务端拦截重训并禁用按钮`() {
        val h = Harness(emptyList())
        val tasks = mutableListOf<Runnable>()
        val server = ReviewServer(h.session, executor = { tasks.add(it) }, retrain = { error("不应启动") })
        val view = server.view().toLong()
        h.table = "# title\tyear\n虚构旧行\t2026\n"
        val reply = server.startRetrain(view)
        assertTrue(tasks.isEmpty())
        assertEquals(200, reply.code)
        val body = reply.body.substringAfter("<body>").substringBefore("<script>")
        assertTrue(body.contains("清退欠账 1"))
        assertTrue(body.contains("disabled onclick=\"post('/retrain'"))
        assertFalse(body.contains("可以收工"))
    }

    @Test
    fun `未接重训的空窗口不引导点击不可用操作`() {
        val session = Harness(emptyList()).session
        val html = ReviewServer(session).render(null)
        assertFalse(html.contains("post('/retrain','')"))
        assertFalse(html.contains("请点「重训"))
    }

    @Test
    fun `搜索完整题名时保留分隔符和加号并只解码一次`() {
        val title = "桥&路+灯%20"
        val session = Harness(listOf(video("1", title), video("2", "桥边"))).session
        repeat(4) { session.esc() }
        val uri = java.net.URI("/search?q=" + java.net.URLEncoder.encode(title, "UTF-8"))
        val html = ReviewServer(session).renderSearch(uri)
        assertTrue(html.contains("桥&amp;路+灯%20"))
        assertFalse(html.contains("桥边"))
    }

    @Test
    fun readyPageProvidesLocalProgressAndACancellationControl() {
        val html = ReviewServer(Harness(emptyList()).session, retrain = { error("不应启动") }).render(null)
        val body = html.substringAfter("<body>").substringBefore("<script>")
        assertTrue(body.contains("id=\"retrain-status\""))
        assertTrue(body.contains("取消准备"))
    }

    private fun ReviewServer.view(): String =
        render(null).substringAfter("data-view=\"").substringBefore('"').also { it.toLong() }

    @Test
    fun `迟到的确认不能提交新判由或操作下一张`() {
        val h = Harness()
        val server = ReviewServer(h.session)
        val first = server.view()
        assertTrue(server.submit("/act", "key=2&view=$first") is Outcome.NeedConfirm)
        val second = server.view()
        assertTrue(server.submit("/act", "key=3&view=$second") is Outcome.NeedConfirm)
        val third = server.view()
        assertTrue(server.submit("/act", "key=Enter&view=$second") is Outcome.Failed)
        assertTrue(server.submit("/act", "key=Enter") is Outcome.Failed)
        assertEquals("", h.ledger)
        assertTrue(server.submit("/act", "key=Enter&view=$third") is Outcome.Advanced)
        assertTrue(server.submit("/act", "key=Enter&view=$third") is Outcome.Failed)
        server.view()
        assertTrue(server.submit("/act", "key=1&view=$first") is Outcome.Failed)
        assertTrue(server.submit("/pull", "key=abc&view=$first") is Outcome.Failed)
        assertEquals(Verdict.RED_REJECT, ReviewLedger.parse(h.ledger).single().verdict)
        assertEquals("2", h.session.current()?.row?.id)
    }

    @Test
    fun `台账在渲染后发生变化时拒绝旧卡数字键`() {
        val h = Harness()
        val server = ReviewServer(h.session)
        val first = server.view()
        h.ledger = "E\t1\t总裁的替身新娘\t2026\t未比\tkeep\tnote\t2026-10-25T09:00\n"
        val saved = h.ledger
        assertTrue(server.submit("/act", "key=1&view=$first") is Outcome.Failed)
        assertEquals(saved, h.ledger)
        assertEquals("2", h.session.current()?.row?.id)
    }

    @Test
    fun `预置库查无此条的实话要上屏`() {
        val h = Harness()
        h.notInAsset = true
        h.session.actKey("2")
        val out = h.session.confirm() as Outcome.Advanced
        val html = ReviewServer(h.session).render(out)
        assertTrue("横幅要说清预置库没动：$html", html.contains("预置片库里没有可清退的活行"))
    }

    @Test
    fun `最后一条清退时队列排空也要把实话上屏`() {
        val h = Harness(rowsIn = listOf(video("2", "血色长桥")))
        h.notInAsset = true
        assertTrue("仍要先二次确认", h.session.actKey("2") is Outcome.NeedConfirm)
        val out = h.session.confirm() as Outcome.Advanced
        assertNull("队列这时已经排空", out.nextKey)
        val html = ReviewServer(h.session).render(out)
        assertTrue("队列已空不等于可以把实话吞掉：$html", html.contains("预置片库里没有可清退的活行"))
        assertTrue("空队列的提示仍要在：$html", html.contains("队列已空"))
    }

    @Test
    fun `刷新（GET 根路径）要重放待确认横幅`() {
        val h = Harness()
        assertTrue(h.session.actKey("2") is Outcome.NeedConfirm)
        val html = ReviewServer(h.session).render(null)
        assertTrue("按 Enter 确认必须还在：$html", html.contains("按 Enter 确认"))
        assertTrue("横幅要指名清退后果：$html", html.contains("预置片库"))
    }

    @Test
    fun `没有待确认时刷新不许凭空冒出横幅`() {
        val h = Harness()
        assertFalse("平时刷新不该假装有确认在等",
            ReviewServer(h.session).render(null).contains("按 Enter 确认"))
    }
}
