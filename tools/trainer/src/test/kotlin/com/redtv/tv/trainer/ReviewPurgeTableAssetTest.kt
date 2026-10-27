package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 派生表是一份**投影**，不是一本人工账。这两条把"投影"钉死：
 * 盘上的文件必须逐字节等于当前台账推出的那张表，且表里每一条在预置库都不能还是活行。
 * 后半句是首轮那张表的真实读数（spec §10.2：165 键在 asset 无活行），
 * 它同时是一条防呆：谁把已判不留的片子又铺回预置库，这里就红。
 */
class ReviewPurgeTableAssetTest {

    private val labels = File(TrainingCorpus.PATH_LABELS)
    private val table = File(ReviewPurgeTable.PATH)
    private val assetDb = File(TrainingCorpus.PATH_DB)

    @Test
    fun `盘上的派生表逐字节等于台账推出的表`() {
        assertTrue("先跑 bash ./gradlew --offline :tools:trainer:review --args=\"--derive-table\"", table.isFile)
        val derived = ReviewPurgeTable.derive(
            ReviewLedger.negativesOf(ReviewLedger.parse(labels.readText(Charsets.UTF_8)))
        )
        assertEquals(
            "派生表被手改过（或台账变了没重派）：差在→" +
                ReviewPurgeTable.drift(table.readText(Charsets.UTF_8), derived),
            derived,
            table.readText(Charsets.UTF_8)
        )
    }

    @Test
    fun `派生表里每一条在预置库都不是活行`() {
        val live = LibrarySource.readRows(assetDb).filter { it.live }.map { it.key }.toSet()
        val rows = ReviewPurgeTable.parse(table.readText(Charsets.UTF_8), ReviewPurgeTable.PATH)
        val offenders = rows.filter { live.contains(mergeKey(it.title, it.year)) }
        assertTrue(
            "这些键在 asset 里还是活行，设备迁移会把预置库的片子也退掉：$offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun `派生表首行固定为表头且不带时间戳`() {
        val first = table.readLines().first()
        assertEquals(ReviewPurgeTable.HEADER, first)
        assertTrue("表里不许出现日期（哈希每轮都变，开机迁移就每轮白重放）", first.none { it.isDigit() })
    }
}
