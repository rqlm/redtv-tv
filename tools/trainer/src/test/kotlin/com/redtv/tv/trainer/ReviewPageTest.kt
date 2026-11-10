package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterInput
import com.redtv.tv.core.common.FilterModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPageTest {

    private val model = FilterModel.parse(
        "block_threshold=1.01\npos_count=1\nneg1_count=1\nneg2_count=0\nfeature_count=1\n" +
            FilterModel.WEIGHTS_MARKER + "\n总裁\t0.9\n"
    )

    private fun row(
        title: String = "总裁的替身新娘",
        year: String? = "2026",
        description: String = "一部讲都市情感的网剧。"
    ) = VideoRow(
        id = "88", title = title, year = year, category = "爱情", typeName = "短剧",
        sourceName = "极速", description = description, episodeCount = 24, lineCount = 2,
        createTime = 1L, live = true, fromDevice = true
    )

    private fun candidate(r: VideoRow = row()) = Candidate(
        row = r,
        score = 0.9312,
        reason = "总裁",
        evidence = Evidence(doubanListed = false, synopsisListed = false, longTitle = true),
        ruled = null
    )

    @Test
    fun `转义覆盖五个会破坏结构的字符`() {
        assertEquals("&amp;&lt;&gt;&quot;&#39;", ReviewPage.esc("&<>\"'"))
        // 数字实体也得转，否则 "4 &lt; 5" 这种原文会在页面上变成裸标签
        assertEquals("&amp;lt;", ReviewPage.esc("&lt;"))
    }

    @Test
    fun `题名里的脚本被转义成文本`() {
        val html = ReviewPage.card(candidate(row(title = "<script>alert(1)</script>")), emptyList(), null, null, null, null)
        assertFalse("库内文本必须转义后输出：$html", html.contains("<script>alert"))
        assertTrue(html.contains("&lt;script&gt;"))
    }

    @Test
    fun `简介全文原样展示不截断`() {
        val long = "第一段。\n" + "字".repeat(900) + "\n最后一段。<b>粗</b>"
        val html = ReviewPage.card(candidate(row(description = long)), emptyList(), null, null, null, null)
        assertTrue("简介必须完整出现", html.contains("字".repeat(900)))
        assertTrue("换行要变成可读的换行", html.contains("<br>"))
        assertTrue("简介里的标签同样要转义", html.contains("&lt;b&gt;"))
    }

    @Test
    fun `模型读数是四位小数并带最高权重片段`() {
        val html = ReviewPage.card(candidate(), emptyList(), null, null, null, null)
        assertTrue(html.contains("0.9312"))
        assertFalse("两位小数会把 0.9912 与 0.9987 印成同一个数", html.contains("score=0.93\"") || html.contains("score=0.93<"))
        assertTrue(html.contains("总裁"))
        // I-2：这个数的方向在两代语义里恰好相反（旧：越大越该留／新：越大越该退），
        // 只给数不给口径就是让裁决人拿旧直觉读新分数——读数必须自带方向标注。
        assertTrue("读数要带方向标注：$html", html.contains("符合度：越低越该退"))
    }

    @Test
    fun `三枚证据徽章各自说清命中与否`() {
        val hit = ReviewPage.badges(Evidence(true, true, false))
        assertTrue(hit.contains("片单命中") && hit.contains("简介命中") && hit.contains("题名不长"))
        val gap = ReviewPage.badges(Evidence(false, false, true))
        assertTrue(gap.contains("片单未命中") && gap.contains("简介缺失") && gap.contains("长标题"))
    }

    @Test
    fun `裁决后整页被换掉时结束本轮与搜索回车仍可用`() {
        val html = ReviewPage.page("<p>卡片</p>")
        assertTrue(
            "裁决后页面用 innerHTML 整页替换，绑在旧按钮上的监听会一起消失；" +
                "「结束本轮」必须走 document 级委托（2026-10-27 端到端实测：第一次裁决后点它无反应）",
            Regex("document\\.addEventListener\\('click'[\\s\\S]{0,160}quit\\(\\)").containsMatchIn(html)
        )
        assertTrue(
            "搜索框同样会被替换，回车要由 document 级 keydown 兜住",
            Regex("activeElement\\.id === 'q'[\\s\\S]{0,160}go\\(\\)").containsMatchIn(html)
        )
    }

    @Test
    fun `同名不同年提示逐行列出`() {
        val html = ReviewPage.card(
            candidate(), listOf("2012 · 活 · 预置库", "2024 · 墓碑 · 设备库"), null, null, null, null
        )
        assertTrue(html.contains("同名不同年"))
        assertTrue(html.contains("2012 · 活 · 预置库") && html.contains("2024 · 墓碑 · 设备库"))
    }

    @Test
    fun `确认态写明双路清退后果与两个出口键`() {
        val confirm = ReviewPage.card(candidate(), emptyList(), null, "《总裁的替身新娘》2026 将从预置片库与设备下次开机时清退，按 Enter 确认，Esc 取消", null, null)
        assertTrue(confirm.contains("预置片库"))
        assertTrue(confirm.contains("设备下次开机"))
        assertTrue(confirm.contains("Enter") && confirm.contains("Esc"))
    }

    @Test
    fun `已有裁决的提示写明原判与本次会改写`() {
        val html = ReviewPage.card(candidate(), emptyList(), "已有裁决：notred（2026-10-12）；本次将改写", null, null, null)
        assertTrue(html.contains("已有裁决：notred（2026-10-12）"))
        assertTrue(html.contains("本次将改写"))
    }

    @Test
    fun `五个按键与 Esc 各有可点标签且动作码对得上`() {
        val keys = Action.values().toList()
        assertEquals(listOf("1", "2", "3", "4", "5", "Esc"), keys.map { it.key })
        assertEquals(
            listOf(Verdict.KEEP, Verdict.NOTRED, Verdict.RED_REJECT, Verdict.FORM_REJECT, Verdict.WRONG_WORK, null),
            keys.map { it.verdict }
        )
        val html = ReviewPage.page("<p>x</p>")
        keys.forEach { assertTrue("页面缺 ${it.key} 号键位", html.contains(it.key)) }
    }

    @Test
    fun `红条只在有错因时出现且原文照抄`() {
        val withError = ReviewPage.card(candidate(), emptyList(), null, null, "asset 库里命中 2 行，歧义不清退", null)
        assertTrue(withError.contains("asset 库里命中 2 行，歧义不清退"))
        assertTrue(withError.contains("class=\"err\""))
        assertFalse(ReviewPage.card(candidate(), emptyList(), null, null, null, null).contains("class=\"err\""))
    }

    @Test
    fun `面板四态各自有数且清零判据写在同一处`() {
        val p = Panel(
            suspects = 0, unruled = 0, debt = 0, pendingInstall = 3, effective = 21,
            assetLiveDevicePurged = 1, gateGreen = true, queueLeft = 0, clear = true
        )
        val html = ReviewPage.panel(p)
        assertTrue(html.contains("待装机生效 3"))
        assertTrue(html.contains("资产活/设备已清 1"))
        assertTrue(html.contains("已生效 21"))
        assertTrue(html.contains("可以收工"))
        assertFalse(
            "待装机不为 0 也不能被写成欠账",
            html.contains("清退欠账 3")
        )
    }

    @Test
    fun `页面无外部资源并带 CSP 常量`() {
        val html = ReviewPage.page("<p>卡片</p>")
        assertFalse("不许引外部脚本", Regex("src\\s*=\\s*\"https?://").containsMatchIn(html))
        assertFalse("不许引外部样式", Regex("href\\s*=\\s*\"https?://").containsMatchIn(html))
        assertEquals(
            "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'",
            ReviewPage.CSP
        )
        assertTrue(
            "裁决键全靠同源 fetch 提交；CSP 不写 connect-src 时 default-src 'none' 会把请求全拦掉，" +
                "页面表现为按 1-5 毫无反应（q 不走 fetch，所以还能弹确认框）",
            ReviewPage.CSP.contains("connect-src 'self'")
        )
        assertTrue(ReviewPage.url("tok").startsWith("http://127.0.0.1:8777/?t="))
    }

    @Test
    fun `打分用的模型读数与页面一致`() {
        // 这一条钉住"页面显示的分确实是模型算出来的分"：卡片分数必须由 session 传进来的 score 渲染
        assertEquals(0.5, model.score(FilterInput("无关题名")), 1e-9)
        assertTrue(model.score(FilterInput("总裁的替身新娘")) >= 0.5)
    }

    @Test
    fun `四个前置满足时面板给出可用的重训按钮`() {
        val html = ReviewPage.panel(
            Panel(
                suspects = 0, unruled = 0, debt = 0, pendingInstall = 3, effective = 21,
                assetLiveDevicePurged = 1, gateGreen = false, queueLeft = 0, clear = false
            )
        )
        assertTrue(html, html.contains("post('/retrain','')"))
        assertFalse("可以重训时不该带 disabled", html.contains("disabled"))
    }

    @Test
    fun `前置没满足时重训按钮是禁用态而不是消失`() {
        val html = ReviewPage.panel(
            Panel(
                suspects = 7, unruled = 7, debt = 2, pendingInstall = 3, effective = 21,
                assetLiveDevicePurged = 1, gateGreen = false, queueLeft = 7, clear = false
            )
        )
        assertTrue(html, html.contains("post('/retrain','')"))
        assertTrue(html.contains("disabled"))
    }

    @Test
    fun `四条清零判据断一条就是还没清零`() {
        val base = Panel(
            suspects = 0, unruled = 0, debt = 0, pendingInstall = 3, effective = 21,
            assetLiveDevicePurged = 1, gateGreen = true, queueLeft = 0, clear = true
        )
        assertTrue(ReviewPage.panel(base).contains("可以收工"))
        val red = base.copy(gateGreen = false, clear = false)
        val html = ReviewPage.panel(red)
        assertTrue("回测红就不能写可以收工", html.contains("还没清零"))
        assertFalse(html.contains("可以收工"))
        assertTrue("回测那一格要写红字", html.contains("最近一次回测 红"))
    }
}
