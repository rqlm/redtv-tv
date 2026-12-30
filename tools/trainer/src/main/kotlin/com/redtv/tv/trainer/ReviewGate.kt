package com.redtv.tv.trainer

import java.io.File
import java.io.IOException

/** 旧词表收工依据。历史表固定 12 列，批次证明随回测报告一起备份和回退。 */
enum class ReviewGate(val label: String) {
    GREEN("最近一次回测 绿"),
    RED("最近一次回测 红或无法核实"),
    PENDING("本批待回测");

    companion object {
        private const val MARKER = "\n<!-- review-gate-v1 "

        private fun digest(text: String) = ReviewIo.sha256Hex(text.replace("\r\n", "\n").toByteArray())

        // 同一分钟可能生成相同的末行，核对完整历史才能区分两次重训。
        internal fun bind(report: String, ledger: String, history: String): String {
            val body = report.substringBeforeLast(MARKER)
            return "$body$MARKER${digest(ledger)} ${digest(history)} ${digest(body)} -->\n"
        }

        internal fun read(root: File, ledger: String): ReviewGate {
            val historyFile = File(root, Retrain.PATH_HISTORY)
            if (!historyFile.exists()) return PENDING
            return try {
                val history = historyFile.readText()
                val model = md5(File(root, PATH_MODEL).readBytes())
                val report = File(root, PATH_REPORT).readText().replace("\r\n", "\n")
                when {
                    history.lineSequence().first() != Retrain.HEADER || !Retrain.gateGreen(history, model) -> RED
                    GeneratedHygiene.reportMd5(report) != model -> RED
                    report != bind(report, ledger, history) -> PENDING
                    else -> GREEN
                }
            } catch (_: IOException) {
                RED
            }
        }
    }
}
