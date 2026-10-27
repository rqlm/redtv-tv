package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessFlowTest {

    /** 与 Step 4 要写进 agents.md 的那一节**逐字同源**：这条用例就是那节文字的镜子，改一处必须改两处 */
    private val good = """
## 影视内容过滤闭环（MOD-1，内容类改动必走）

新增/恢复条目、改分类与黑名单、清退、重训模型，一律按同一顺序：

1. `bash ./gradlew --offline :tools:trainer:review` 开窗口，强制从设备重拉片库；
2. 逐条裁决「留 / 不留」；不留当场双路清退（labels → asset 墓碑 → `review_purges.tsv`）；
3. 批次收尾点「重训 + 回测」，四道门槛全绿才算通过；
4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。

只对内容改动生效；日常构建、临时验证包、纯代码修复不受本条约束。含内容改动的正式交付包必须在清零后打。

生成件不许手改：`review_purges.tsv`、`mod1_corpus.tsv`、`filter_model.txt`、`backtest.md`、
`retrain_history.tsv` 全部由工具生成；`labels.tsv` 是唯一的人手裁决账本。工具不提交、不 push、不装机。
""".trimIndent()

    @Test
    fun `逐字块一条不差才算合规`() {
        ProcessFlow.REQUIRED.forEach {
            assertTrue("正文缺 [$it]", good.contains(it))
        }
        assertTrue("合规文本必须零问题，实测 ${ProcessFlow.check(good)}", ProcessFlow.check(good).isEmpty())
    }

    @Test
    fun `少了收工四件那句就点名它`() {
        val cut = good.replace("4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。", "4. （略）")
        val p = ProcessFlow.check(cut)
        assertEquals(1, p.size)
        assertTrue("要按缺句报并且点出那句：$p", p[0].contains("缺句") && p[0].contains("存疑 0、未裁 0"))
    }

    @Test
    fun `整节不见了要十六条全报缺句而不是静默`() {
        val p = ProcessFlow.check("# 别的标题\n\n随便写点什么。\n")
        assertEquals(ProcessFlow.REQUIRED.size, p.size)
        assertTrue(p.all { it.contains("缺句") })
    }

    /**
     * 顺序也要管：`review_purges.tsv` 在「不留当场双路清退（…）」里先露过一次脸，
     * 但 REQUIRED 把它排在「生成件不许手改」之后——所以 [ProcessFlow.check] 必须是从上一条命中处
     * 往后找，而不是全文 indexOf。写成全文 indexOf 的话第二条断言就红了（清单被删后仍能在前面找到它）。
     */
    @Test
    fun `同名短语提前出现不算数必须按顺序往后找`() {
        val reordered = good.replace(
            "4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。",
            "4. 收工面板必须同时显示：存疑 0、未裁 0、清退欠账 0、最近一次回测绿。（生成件不许手改）"
        )
        assertTrue("零问题：$reordered", ProcessFlow.check(reordered).isEmpty())
        val moved = good.replace(
            "生成件不许手改：`review_purges.tsv`、`mod1_corpus.tsv`、`filter_model.txt`、`backtest.md`、\n`retrain_history.tsv` 全部由工具生成；`labels.tsv` 是唯一的人手裁决账本。工具不提交、不 push、不装机。",
            "生成件不许手改。"
        )
        val p = ProcessFlow.check(moved)
        assertTrue("五件清单被删后要按缺句报：$p", p.any { it.contains("缺句") && it.contains("filter_model.txt") })
        assertTrue(
            "review_purges.tsv 仍只在第 2 步出现过，必须报「顺序不对」而不是当作满足：$p",
            p.any { it.contains("顺序不对") && it.contains("review_purges.tsv") }
        )
    }

    @Test
    fun `清洁检出没有 agents 指令文件时报 null 而不是空清单`() {
        val absent = java.io.File(System.getProperty("java.io.tmpdir"), "no-such-workspace-${System.nanoTime()}/agents.md")
        assertNull(ProcessFlow.checkReal(absent.parentFile))
    }
}
