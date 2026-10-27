package com.redtv.tv.trainer

/** 入队判据与排序（spec §7.2/§7.3） */
object ReviewQueue {

    /** 非红置信度线：与复查页角标同一档，低于它的只有证据缺口才捞进来 */
    const val LINE = 0.75

    fun admitted(c: Candidate): Boolean = c.row.live && c.ruled == null &&
        (c.score >= LINE || c.evidence.gap)

    data class Result(
        val queue: List<Candidate>,
        val suspects: Int,
        val ruled: Int,
        val skipped: Int
    )

    private val order = compareByDescending<Candidate> { it.score }
        .thenByDescending { it.evidence.gap }
        .thenBy { it.row.createTime }
        .thenBy { it.row.key }

    fun build(all: List<Candidate>, skipped: Set<String>, dropped: Set<String>): Result {
        val open = all.filter { admitted(it) }
        val head = open.filter { it.row.key !in skipped && it.row.key !in dropped }.sortedWith(order)
        val tail = open.filter { it.row.key in skipped && it.row.key !in dropped }.sortedWith(order)
        return Result(
            queue = head + tail,
            suspects = open.count { it.score >= LINE },
            ruled = all.count { it.ruled != null },
            skipped = tail.size
        )
    }
}
