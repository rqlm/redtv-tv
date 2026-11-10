package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterModel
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
            gateGreen = true,
            now = { "2026-10-29T10:00" }
        )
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
