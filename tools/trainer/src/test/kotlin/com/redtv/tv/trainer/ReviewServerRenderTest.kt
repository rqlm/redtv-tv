package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterModel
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

    private inner class Harness {
        var ledger = ""
        var table: String? = ReviewPurgeTable.derive(emptyList())
        var notInAsset = false

        val session = ReviewSession(
            model = model,
            rows = listOf(video("1", "总裁的替身新娘"), video("2", "血色长桥")),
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
        assertTrue("横幅要说清预置库没动：$html", html.contains("预置片库里本就没有"))
    }
}
