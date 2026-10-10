package com.redtv.tv.core.spider

/**
 * 一轮采集的分段游标。
 *
 * 为什么要分段：Android 的 JobScheduler 对单个 job 有 600 秒硬限时，到点系统直接下发 onStop，
 * WorkManager 就把 Worker 掐了。真机实测（雷电 Android 9，2026-10-10）：一轮 6 个源在 200 页上限下
 * 要跑 20 多分钟，于是每 10 分钟被强杀一次、退避 60 秒后**整轮从第 1 页重来**，排在后面的源一次都没采过，
 * 这轮的结论行也永远打不出来。分段 + 断点游标让它在一个 600 秒窗口里确实往前挪一截。
 *
 * 判断和编解码都放成不依赖 Android 的纯函数：游标写坏了会让半轮旧账当成新账，得钉在单测里。
 */
internal object CollectRound {

    /**
     * 单段预算。留一半给收尾：页与页之间才检查预算，最后一格的请求重试、写库、落游标都在这半里；
     * 贴着 600 秒设预算等于把收段时机交给系统。
     */
    const val SEGMENT_BUDGET_MS = 5 * 60 * 1000L

    /** 系统强杀单个 job 的位置（600 秒）。预算必须严格小于它，这是这条设计的唯一硬约束 */
    const val SYSTEM_JOB_LIMIT_MS = 600_000L

    /**
     * 一轮最多摊多久。摊到这个时间还没跑完，就当它是上一代留下的旧账整轮重开：
     * 源内容在变、片库可能被动过，拿半轮旧结论给这轮定案比重来一次更糟。
     */
    const val ROUND_EXPIRY_MS = 12 * 60 * 60 * 1000L

    /** 段内是否该收工：只在页边界问，一次一问 */
    fun outOfBudget(elapsedMs: Long): Boolean = elapsedMs >= SEGMENT_BUDGET_MS

    /** 0/负数是"没有这轮"的意思，一律按过期处理，别让一条空记录挡住整轮重开 */
    fun roundExpired(roundStartedAt: Long, nowMs: Long): Boolean =
        roundStartedAt <= 0L || nowMs - roundStartedAt >= ROUND_EXPIRY_MS
}

/**
 * 段间断点：同一个源剩下的部分从这里接着跑。
 * [page] 是"下一页要采的页"而不是"刚采完的页"——续跑时直接从它起步，不用再回头扫。
 */
data class CollectCursor(
    val siteId: Long,
    val typeId: Int,
    val page: Int
)

/** 同一个源被收段切成两半时，前半段的计数要带过去跟后半段相加，否则总账会少报 */
data class PendingSite(
    val siteId: Long,
    val cursor: CollectCursor,
    val outcome: SiteOutcome
)

/**
 * 一轮采集的中间态：跑完的源、正在跑的那半段、这轮开跑的时间。
 * 只存游标不存计数的话，跨段的结论行就没法汇总，[CollectVerdict] 会只看最后几个源。
 */
data class RoundState(
    val startedAt: Long,
    val done: List<SiteOutcome>,
    val pending: PendingSite?
) {

    /** 已经算到账里的源 id：续跑时跳过它们，一个源不该被采两遍 */
    val doneSiteIds: Set<Long> get() = done.map { it.siteId }.toSet()

    /** 这轮的结论只看已经跑完的源；正在跑的那半段还没定局，不参与判死 */
    fun verdict(): CollectVerdict = CollectOutcome.verdict(done)

    fun summary(): String? = CollectOutcome.summary(done)
}

/**
 * 游标的字符串化。三行式：头一行是轮次时间，之后每个记录一行 `s`，其后跟 0 或多行 `f`。
 *
 * 故意不用 JSON：这里只有我们自己在读写，且一旦格式错了要能整轮重开而不是抛异常。
 * 手写编解码换来的是"读不懂就返回 null"这条唯一失败路径，比让解析器在半路上炸好交代。
 */
internal object RoundStateCodec {

    private const val SEP = '\t'
    private const val HEADER = "r"
    private const val SITE = "s"
    private const val FAIL = "f"
    private const val NONE = "-"
    private const val PENDING = "p"

    /** 定长字段数：跑完的源 11 格，半成品多带 typeId/page 两格 */
    private const val SITE_FIELDS = 11
    private const val PENDING_FIELDS = 13

    fun encode(state: RoundState): String = buildString {
        append(HEADER).append(SEP).append(state.startedAt)
        state.done.forEach { site -> appendRecord(site, null, site.failures) }
        state.pending?.let { p -> appendRecord(p.outcome, p.cursor, p.outcome.failures) }
    }

    private fun StringBuilder.appendRecord(site: SiteOutcome, cursor: CollectCursor?, failures: List<SiteFailure>) {
        append('\n').append(SITE).append(SEP).append(site.siteId).append(SEP).append(clean(site.name))
            .append(SEP).append(site.scanned).append(SEP).append(site.newVideos)
            .append(SEP).append(site.duplicates).append(SEP).append(site.newLines)
            .append(SEP).append(site.rejected).append(SEP).append(site.stoppedAtPage ?: NONE)
            .append(SEP).append(if (site.pageCountUnknown) 1 else 0)
        if (cursor == null) {
            append(SEP).append(NONE)
        } else {
            append(SEP).append(PENDING).append(SEP).append(cursor.typeId).append(SEP).append(cursor.page)
        }
        failures.forEach { failure -> append('\n').append(FAIL).append(SEP).append(encodeFailure(failure)) }
    }

    /**
     * 读不懂就返回 null，调用方整轮重开。这里不做"尽量救回来"：
     * 半条记录救活了，下一段就会把缺的那截当成已经采过，那是比重来一次更坏的结局。
     */
    fun decode(raw: String?): RoundState? {
        if (raw.isNullOrBlank()) return null
        val lines = raw.split('\n')
        val header = lines[0].split(SEP)
        if (header.size != 2 || header[0] != HEADER) return null
        val startedAt = header[1].toLongOrNull() ?: return null

        val done = mutableListOf<SiteOutcome>()
        var pending: PendingSite? = null
        var current: Decoded? = null

        // 一轮里最多只有"当前这个源"是半成品；出现第二个就是账本被写花了
        fun accept(record: Decoded): Boolean {
            val site = record.outcome.copy(failures = record.failures)
            val cursor = record.cursor
            if (cursor == null) {
                done += site
                return true
            }
            if (pending != null) return false
            pending = PendingSite(site.siteId, cursor, site)
            return true
        }

        for (index in 1 until lines.size) {
            val parts = lines[index].split(SEP)
            when (parts.firstOrNull()) {
                SITE -> {
                    current?.let { if (!accept(it)) return null }
                    current = decodeSite(parts) ?: return null
                }
                FAIL -> {
                    val record = current ?: return null
                    val failure = decodeFailure(parts.drop(1)) ?: return null
                    current = record.copy(failures = record.failures + failure)
                }
                else -> return null
            }
        }
        current?.let { if (!accept(it)) return null }
        return RoundState(startedAt, done, pending)
    }

    private data class Decoded(val outcome: SiteOutcome, val cursor: CollectCursor?, val failures: List<SiteFailure>)

    private fun decodeSite(parts: List<String>): Decoded? {
        val pending = parts.size == PENDING_FIELDS && parts[10] == PENDING
        if (parts.size != if (pending) PENDING_FIELDS else SITE_FIELDS) return null
        val siteId = parts[1].toLongOrNull() ?: return null
        val scanned = parts[3].toIntOrNull() ?: return null
        val newVideos = parts[4].toIntOrNull() ?: return null
        val duplicates = parts[5].toIntOrNull() ?: return null
        val newLines = parts[6].toIntOrNull() ?: return null
        val rejected = parts[7].toIntOrNull() ?: return null
        // "-" 走到 toIntOrNull 得 null：没触顶就是 null，语义正好对上
        val stoppedAtPage = parts[8].toIntOrNull()
        if (parts[9] != "0" && parts[9] != "1") return null
        if (!pending && parts[10] != NONE) return null
        val outcome = SiteOutcome(
            siteId = siteId,
            name = parts[2],
            scanned = scanned,
            newVideos = newVideos,
            duplicates = duplicates,
            newLines = newLines,
            rejected = rejected,
            stoppedAtPage = stoppedAtPage,
            pageCountUnknown = parts[9] == "1"
        )
        if (!pending) return Decoded(outcome, null, emptyList())
        val typeId = parts[11].toIntOrNull() ?: return null
        val page = parts[12].toIntOrNull() ?: return null
        return Decoded(outcome, CollectCursor(siteId, typeId, page), emptyList())
    }

    private fun encodeFailure(failure: SiteFailure): String = when (failure) {
        is SiteFailure.Unreachable -> "U$SEP$NONE$SEP$NONE$SEP${clean(failure.reason)}"
        is SiteFailure.BadAddress -> "A$SEP$NONE$SEP$NONE$SEP${clean(failure.reason)}"
        is SiteFailure.Interrupted -> "I$SEP${failure.typeId}$SEP${failure.page}$SEP${clean(failure.reason)}"
    }

    private fun decodeFailure(parts: List<String>): SiteFailure? {
        if (parts.size != 4) return null
        return when (parts[0]) {
            "U" -> SiteFailure.Unreachable(parts[3])
            "A" -> SiteFailure.BadAddress(parts[3])
            "I" -> {
                val typeId = parts[1].toIntOrNull() ?: return null
                val page = parts[2].toIntOrNull() ?: return null
                SiteFailure.Interrupted(typeId, page, parts[3])
            }
            else -> null
        }
    }

    /** 字段里出现分隔符或换行就等于把格式拆开了：源名和失败原因都是外来文本，必须先压平 */
    private fun clean(value: String): String =
        value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
}

/**
 * 同一个源被收段切成两半时的合并。计数相加，失败列表拼接——
 * 前半段里"某个分类第 40 页中断"这种记录不能被后半段覆盖掉，那正是这轮没采干净的原因。
 */
internal fun SiteOutcome.merge(other: SiteOutcome): SiteOutcome = copy(
    siteId = if (siteId != 0L) siteId else other.siteId,
    name = name.ifBlank { other.name },
    scanned = scanned + other.scanned,
    newVideos = newVideos + other.newVideos,
    duplicates = duplicates + other.duplicates,
    newLines = newLines + other.newLines,
    rejected = rejected + other.rejected,
    failures = failures + other.failures,
    // 触顶只认第一次：前半段真撞过上限就是缺了一截，后半段正常收尾不能把它抹掉。
    // 收段本身不写 stoppedAtPage（断点还在后面），所以前半段的 null 不会挡掉后半段的触顶。
    stoppedAtPage = stoppedAtPage ?: other.stoppedAtPage,
    pageCountUnknown = pageCountUnknown || other.pageCountUnknown
)
