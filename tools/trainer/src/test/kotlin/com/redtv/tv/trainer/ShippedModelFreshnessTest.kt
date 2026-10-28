package com.redtv.tv.trainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 随包模型与教材派生表的**同源性**判据：盘上这两件，必须**恰好**是"当前教材现场重训"的产物。
 *
 * 为什么不用写死的指纹（活条目 879、分布指纹 529/52/322/174）：人工裁决本来就要改片库、改教材、
 * 改模型。指纹钉的是某一天的读数，于是「裁决 → 重训 → 门禁全绿」这条闭环在第一次合法裁决后就断了
 * ——门禁红的是"读数变了"，不是"内容错了"，而重训恰恰是让它变的那一步。2026-10-28 起改成同源性判据：
 * **教材变了而没重训 / 模型被手改 / 派生表与模型不同源，三种坏法一种都放不过，合法重训却一路绿。**
 *
 * `runTraining` 的模型文本**不依赖** `previous`（上一版模型只用来在报告第 7 节印差异），
 * 所以这里传 null 重训一遍，产物与真实 `train` 写出的模型逐字节相同——这条判据才立得住。
 *
 * 本文件**只读不写**：它不比模型好坏，只比"盘上这份是不是当前教材算出来的那份"。
 */
class ShippedModelFreshnessTest {

    private val shippedModel by lazy { File(PATH_MODEL) }
    private val shippedCorpus by lazy { File(TrainingCorpus.PATH_OUT) }

    @Test
    fun `随包模型必须等于当前教材现场重训的产物`() {
        assertTrue("没有随包模型：先跑 bash ./gradlew --offline :tools:trainer:train", shippedModel.isFile)
        val fresh = runTraining(previous = null)
        val onDisk = shippedModel.readText(Charsets.UTF_8)
        assertEquals(
            "随包模型与「当前教材现场重训」的产物不是同一份：要么教材改了没重训，要么模型被手改过",
            fresh.text, onDisk
        )
    }

    @Test
    fun `教材派生表必须等于当前教材现场派生的产物`() {
        assertTrue("没有教材派生表：先跑 bash ./gradlew --offline :tools:trainer:train", shippedCorpus.isFile)
        val fresh = TrainingCorpus.toTsv(TrainingCorpus.build())
        assertEquals(
            "教材派生表与「当前裁决源现场派生」的产物不是同一份：要么裁决改了没重训，要么派生表被手改过",
            fresh, shippedCorpus.readText(Charsets.UTF_8)
        )
    }

    /**
     * 派生表头部那行「正样本=预置库活条目(N)」的 N 必须**等于现场数出来的折叠输入行数**——
     * 它曾经写死成 879，于是每裁一次片库就过期一次。现在它由 [TrainingCorpus.build] 现数（剔除 8 部后的
     * 折叠输入行数），这条钉的是"它确实是现数的"，不是"它是某个写死的数"。
     * 用 [TrainingCorpus.readLiveTitles] 会拿到剔除**前**的全活行数，与头部口径不同，永不吻合。
     */
    @Test
    fun `派生表头部的活条目数是现场数出来的`() {
        val header = shippedCorpus.readLines().first { it.startsWith("# 正样本=") }
        val declared = Regex("预置库活条目\\((\\d+)\\)").find(header)?.groupValues?.get(1)?.toIntOrNull()
        assertTrue("派生表头部读不出活条目数：$header", declared != null)
        val live = TrainingCorpus.build().liveTitles
        assertEquals("派生表头部与现场数出来的折叠输入行数对不上", live, declared)
    }
}
