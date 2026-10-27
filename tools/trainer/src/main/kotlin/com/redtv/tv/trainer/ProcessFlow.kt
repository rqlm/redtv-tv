package com.redtv.tv.trainer

import java.io.File

/**
 * spec §12.1：MOD-1 闭环是**固定流程**，不是这个工具的一次性产物——所以它得写进项目指令文件，
 * 而且写进去的措辞要能被机器核对。
 *
 * 指令文件在工作区根 `agents.md`，`redtv-tv/` 里没有同名文件，**它不进 git**。所以：
 * - 仓库内的单测只能校验纯函数（喂夹具文本），也就是 [check]；
 * - 真文件的校验挂在 `review` 启动那一刀上（[checkReal]），清洁检出没有这个文件时只提示、不判死。
 * 这条限制登记为缺口 `REVLOOP-GAP-AGENTS`，不做「往仓库里复制一份再比」的假闭环——
 * 复制进去的那一份没人会改，它绿不说明工作区那一份还写着流程。
 */
internal object ProcessFlow {

    const val NAME = "影视内容过滤闭环"

    /**
     * 必须**按顺序**出现，每一条都是「少它流程就走不通」的那句话，不是装饰。
     * `review_purges.tsv` 等五件在正文里露过两次脸（第 2 步的清退括号里、生成件清单里），
     * 所以 [check] 是从上一条命中处往后找——全文 indexOf 会让清单条目「提前满足」。
     */
    val REQUIRED = listOf(
        "## 影视内容过滤闭环（MOD-1，内容类改动必走）",
        ":tools:trainer:review",
        "强制从设备重拉片库",
        "不留当场双路清退",
        "四道门槛全绿",
        "存疑 0、未裁 0、清退欠账 0、最近一次回测绿",
        "只对内容改动生效",
        "含内容改动的正式交付包必须在清零后打",
        "生成件不许手改",
        "review_purges.tsv",
        "mod1_corpus.tsv",
        "filter_model.txt",
        "backtest.md",
        "retrain_history.tsv",
        "唯一的人手裁决账本",
        "工具不提交、不 push、不装机"
    )

    /** 空清单 = 合规。每条问题自己说清是「缺句」还是「顺序不对」 */
    fun check(text: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        for (s in REQUIRED) {
            val at = text.indexOf(s, from)
            if (at >= 0) {
                from = at + s.length
                continue
            }
            val anywhere = text.indexOf(s)
            out.add(
                if (anywhere < 0) "缺句：[$s]"
                else "顺序不对：[$s] 全文只在第 $anywhere 字出现过，在前一条之后找不到"
            )
        }
        return out
    }

    /** 仓库根的上一级——工作区根。路径由 root 派生，不写盘符（ZX-1 可移植性守卫） */
    fun agentsFile(repoRoot: File): File = File(repoRoot.parentFile, "agents.md")

    /** null 表示这台机器上没有工作区根指令文件（清洁检出）：调用方只能提示，不能据此判死 */
    fun checkReal(repoRoot: File): List<String>? {
        val f = agentsFile(repoRoot)
        return if (f.isFile) check(f.readText(Charsets.UTF_8)) else null
    }

    fun format(problems: List<String>): String = problems.joinToString("\n") { "  ! 流程节：$it" }
}
