package com.redtv.tv.trainer

import com.redtv.tv.core.common.FilterChannel
import com.redtv.tv.core.common.VideoNormalizer
import com.redtv.tv.core.common.Verdict as RouterVerdict

/** 六个键位（spec §8.3）：verdict=null 的那条是跳过，不写台账 */
enum class Action(val key: String, val verdict: Verdict?) {
    KEEP("1", Verdict.KEEP),
    NOTRED("2", Verdict.NOTRED),
    RED_REJECT("3", Verdict.RED_REJECT),
    FORM_REJECT("4", Verdict.FORM_REJECT),
    WRONG_WORK("5", Verdict.WRONG_WORK),
    SKIP("Esc", null);

    fun label(): String = when (this) {
        KEEP -> "留"
        NOTRED -> "不是红色"
        RED_REJECT -> "是红但不要"
        FORM_REJECT -> "形态不符"
        WRONG_WORK -> "挂错简介"
        SKIP -> "跳过"
    }

    companion object {
        fun ofKey(key: String): Action? = values().firstOrNull { it.key == key }
    }
}

/**
 * 清退的三种真结果（spec §9.3）。
 *
 * `NotInAsset` **不是失败**：预置库里没有可清退的活行（题名+年份没命中，或此前已经清退过），
 * 按 spec §9.4 也不算欠账。
 * 但它绝不能被静默当成功——卡片承诺的是「将从预置片库与设备下次开机时清退」，
 * 少说一句就等于让裁决人以为 asset 里已经打过墓碑。
 */
sealed class PurgeOutcome {
    object Purged : PurgeOutcome()
    object NotInAsset : PurgeOutcome()
    data class Failed(val reason: String) : PurgeOutcome()
}

/** 落盘三件事的注入点：单测给假件，`ReviewMain` 给真件（spec §9.3 的写入顺序由会话保证） */
data class Writers(
    val readLedger: () -> String,
    val writeLedger: (String) -> Unit,
    val readPurgeTable: () -> String?,
    val writePurgeTable: (String) -> Unit,
    val purgeAsset: (TitleYearPair) -> PurgeOutcome
)

data class Panel(
    val suspects: Int,
    val unruled: Int,
    val debt: Int,
    val pendingInstall: Int,
    val effective: Int,
    val assetLiveDevicePurged: Int,
    val gate: ReviewGate,
    val queueLeft: Int,
    val deferred: List<String> = emptyList(),
    val tableWarning: String? = null
) {
    val clear: Boolean get() = retrainReady && gate == ReviewGate.GREEN

    /**
     * spec §11.1 四条前置：存疑裁完、未裁清零、清退欠账清零、队列为空。
     * **不含「最近一次回测绿」**——第一次重训之前必然还没有绿行，收进来闭环就把自己锁死了（口径 3）。
     */
    val retrainReady: Boolean get() =
        suspects == 0 && unruled == 0 && debt == 0 && tableWarning == null && queueLeft == 0
}

data class SearchHit(
    val key: String, val title: String, val year: String?, val verdict: Verdict?,
    val inQueue: Boolean = false
)

sealed class Outcome {
    /** `warn`：这一条已经落地了、不需要人再动手，但有一句实话必须当面说（spec §9.3 的「不许看起来答完了」） */
    data class Advanced(val nextKey: String?, val warn: String? = null) : Outcome()
    data class NeedConfirm(val text: String) : Outcome()
    data class Notice(val text: String) : Outcome()
    data class Failed(val text: String) : Outcome()
}

/**
 * 一轮裁决的状态机（spec §8/§9）。
 *
 * 队列每问一次现算：台账是唯一事实源，缓存队列就会在改判/并行写盘时读到过期结论，
 * 而这份数据是要拿去清退片库的。模型前向只在整库第一问打一遍并按行内容记忆化（见 [verdicts]），
 * 后续按键复用同一份分数；队列、台账与 panel 仍然每问一次现算，一样都不跟着缓存。
 *
 * `dropped`（跳过两次）与 `skipped`（跳过一次）分开，就是为了 §9.5 的「未裁」数得对。
 */
class ReviewSession(
    private val scoring: Mod1Scoring,
    private val rows: List<VideoRow>,
    private val evidence: EvidenceIndex,
    private val writers: Writers,
    private val assetLiveKeys: () -> Set<String>,
    private val deviceLiveKeys: Set<String>,
    private val deviceKnownKeys: Set<String>,
    private val reviewGate: (String) -> ReviewGate,
    private val now: () -> String
) {

    private val skipped = HashSet<String>()
    // 同键可对应多条活行或墓碑。暂存和置顶记住当时展示的行，裁决仍实时读台账。
    private val dropped = linkedMapOf<String, VideoRow>()
    private val pinned = linkedMapOf<String, VideoRow>()
    // 同键可有多条活行。重裁覆盖旧决定，人工量归到最后实际裁决的那一行。
    private data class Decision(val row: VideoRow, val verdict: Verdict)
    private val batch = LinkedHashMap<String, Decision>()
    internal data class CardView(val row: VideoRow?, val selection: Action?)

    private var pending: Pair<VideoRow, Action>? = null

    /**
     * 上一次落盘失败卡住的那条。台账可能已经写了、队列已把它排除，但清退/派生表还没做完；
     * 卡片必须停在这儿（spec §8.4），不能让"看起来答完了、实际没落盘"混过去。
     */
    private var stuck: String? = null

    private fun ledgerRows(): List<LedgerRow> =
        runCatching { ReviewLedger.parse(writers.readLedger()) }.getOrDefault(emptyList())

    /**
     * 模型前向的记忆化表（B12-fix1 / S-1：一次全库前向 ≈19 秒，原来每个按键要重打 3–5 遍）。
     *
     * 缓存键**必须是 `title to description`**——也就是 [Mod1Scoring.judge] 的真实输入对，
     * 不许用 `row.key`：`rows` 里同一个 `key` 允许同时存在活行与墓碑行（`search()` 用
     * `distinctBy { it.key }`、`sameKeyLinesOf` 也在处理同键异行），用 key 做键会让一行读到
     * **另一行的简介**打出来的分——那是行为改变，不是提速。
     *
     * 值存**整个 verdict**（fit / reason / channel 三件一起），保住下面那句
     * 「一次 judge：符合度、判由与通道同源」的性质不因走缓存而松动。
     * 时效性不涉及：`rows` 是拉库后的不变快照（见 [rowsSnapshot]）。
     * 这里只缓存「模型分数」这一件纯函数结果——台账、队列与 panel 一律每问一次现算，
     * spec「台账是唯一事实源」那条不变式一个字都没动。
     */
    private val verdicts = HashMap<Pair<String, String>, RouterVerdict>()
    // 重训前必须先裁清队列。保留开局的入队量，否则结果页永远只看见裁清后的 0。
    private var openingReview: BooleanArray? = null

    private fun verdictOf(title: String, description: String): RouterVerdict =
        verdicts.getOrPut(title to description) { scoring.judge(title, description) }

    private fun candidates(decisions: List<LedgerRow> = ledgerRows()): List<Candidate> {
        val ruled = decisions.associate { it.key to it.verdict }
        val all = rows.map { r ->
            val key = r.key
            // 一次 judge：符合度、判由与通道同源，不会出现「分数是一条的、通道是另一条的」那种卡片
            // （同一对 (题名,简介) 在本会话内只真打一次，见 [verdictOf]）
            val v = verdictOf(r.title, r.description)
            Candidate(
                row = r,
                score = v.fit,
                reason = v.reason,
                evidence = evidence.evidenceOf(r.title, r.year),
                ruled = ruled[key],
                channel = v.channel
            )
        }
        if (openingReview == null) {
            // 快照顺序固定，同题同年也按每条活行自己的通道和分数判断。
            openingReview = BooleanArray(all.size) { ReviewQueue.admitted(all[it]) }
        }
        return all
    }

    internal fun backtest(): ReviewBacktest {
        val all = candidates()
        val opening = checkNotNull(openingReview)
        // 同一张卡片在快照中重复出现也只归账一次，报告不消耗真实批次。
        val manualRows = batch.values.mapTo(HashSet()) { it.row }
        val live = all.mapIndexedNotNull { index, c ->
            if (!c.row.live) return@mapIndexedNotNull null
            ReviewBacktest.Row(c, verdictOf(c.row.title, c.row.description), opening[index],
                inBatch = c.row.key in batch, manual = manualRows.remove(c.row))
        }
        return ReviewBacktest(scoring, live, batch.size)
    }

    /**
     * 拉回重裁的条目要能压过"已裁决不进队"：`ReviewQueue` 只收未裁的，所以这里把 pinned 的卡片
     * 直接从全量候选里补回来，否则搜索框拉回来的那条根本不会成为 current。
     */
    fun queue(): List<Candidate> = activeQueue(candidates()).queue

    private fun activeQueue(all: List<Candidate>): ReviewQueue.Result {
        val built = ReviewQueue.build(all, skipped, dropped.keys)
        if (pinned.isEmpty()) return built
        val byRow = all.filter { it.row.key in pinned }.associateBy { it.row }
        val head = pinned.values.mapNotNull { byRow[it] }.asReversed()
        return built.copy(queue = head + built.queue.filterNot { it.row.key in pinned })
    }

    fun current(): Candidate? {
        val s = stuck
        if (s != null) {
            candidates().firstOrNull { it.row.key == s }?.let { return it }
            stuck = null
        }
        return queue().firstOrNull()
    }

    // 对账与红条共用一次读盘。键集合相同也可能缺表、表头损坏或有重复行。
    private class PurgeCheck(writers: Writers) {
        val ledger = runCatching { writers.readLedger() }
        val rows = ledger.mapCatching { ReviewLedger.parse(it) }
        val negatives = ReviewLedger.negativesOf(rows.getOrNull().orEmpty())
        private val disk = runCatching { writers.readPurgeTable() }

        fun keys(): Set<String> = disk.mapCatching { text ->
            ReviewPurgeTable.parse(text.orEmpty(), "盘上派生表").mapTo(HashSet()) { mergeKey(it.title, it.year) }
        }.getOrDefault(emptySet())

        fun warning(): String? {
            val derived = rows.mapCatching { ReviewPurgeTable.derive(negatives) }
                .getOrElse { return "台账读不成：${it.message}" }
            val actual = disk.getOrElse { return "派生表读不成：${it.message}" }
            return ReviewPurgeTable.drift(actual, derived)
        }
    }

    fun panel(): Panel {
        val check = PurgeCheck(writers)
        val built = activeQueue(candidates(check.rows.getOrNull().orEmpty()))
        val rec = ReviewReconcile.compute(
            negatives = check.negatives,
            assetLiveKeys = assetLiveKeys(),
            deviceLiveKeys = deviceLiveKeys,
            deviceKnownKeys = deviceKnownKeys,
            tsvKeys = check.keys()
        )
        val left = built.queue.size
        return Panel(
            suspects = built.suspects,
            unruled = left + dropped.size,
            debt = rec.debt.size,
            pendingInstall = rec.pendingInstall.size,
            effective = rec.effective.size,
            assetLiveDevicePurged = rec.assetLiveDevicePurged.size,
            gate = if (check.rows.isSuccess) reviewGate(check.ledger.getOrThrow()) else ReviewGate.RED,
            queueLeft = left,
            deferred = dropped.keys.toList(),
            tableWarning = check.warning()
        )
    }

    /** §9.1 的自证 note：改判时"当初为什么裁它"要留在同一行里；通道标识说明这一分的证据来自哪一路 */
    fun noteOf(c: Candidate): String = buildString {
        append("score=").append(ReviewIo.formatScore(c.score))
        append(if (c.channel == FilterChannel.SYNOPSIS) "（简介）" else "（题名）")
        // 方向口径（B12-fix1 / I-2）：这行 note 会跟着裁决一起落进台账，日后翻账的人看到的也是这个数——
        // 旧语义「越大越该留」与新语义「越大越该退」在两个时代的台账里长得一模一样。
        // 标在通道标识之后，是为了保住既有那几条「score=数值（通道）」逐字自证的卡片用例。
        append("（符合度：越低越该退）")
        append(" reason=").append(c.reason.ifBlank { "无片段命中" })
        append(" · ")
        if (!c.evidence.doubanListed && !c.evidence.synopsisListed) append("片单未命中/简介缺失")
        else if (!c.evidence.doubanListed) append("片单未命中")
        else if (!c.evidence.synopsisListed) append("简介缺失")
        else append("片单与简介都命中")
        if (c.evidence.longTitle) append("/长标题")
        append(" · ").append(if (c.row.fromDevice) "设备库" else "预置库")
        if (c.row.sourceName.isNotBlank()) append(" · 来源=").append(c.row.sourceName)
        if (c.row.category.isNotBlank()) append(" · 分类=").append(c.row.category)
    }

    internal fun viewOf(card: Candidate?): CardView =
        CardView(card?.row, pending?.takeIf { it.first == card?.row }?.second)

    // 只读取一次当前卡片，校验后直接操作这一行，避免再读台账时换到下一张。
    internal fun submit(view: CardView, key: String, pull: Boolean): Outcome {
        val card = current()
        if (viewOf(card) != view) return Outcome.Failed("卡片或判由已变化，请核对后再操作")
        return when {
            pull -> pullBack(key)
            card == null -> Outcome.Failed("队列已空，没有可裁决的条目")
            key == "Enter" -> confirm(card)
            key == "Esc" && view.selection != null -> cancel()
            else -> actKey(key, card)
        }
    }

    fun actKey(key: String): Outcome = actKey(key, current())

    private fun actKey(key: String, card: Candidate?): Outcome {
        val action = Action.ofKey(key) ?: return Outcome.Failed("不认识的按键 [$key]，只认 1/2/3/4/5/Esc")
        val c = card ?: return Outcome.Failed("队列已空，没有可裁决的条目")
        val out = if (action == Action.SKIP) skip(c) else decide(c, action)
        if (out is Outcome.Failed) stuck = c.row.key
        return out
    }

    /** Enter：只在确认态里有意义，否则什么都不做 */
    fun confirm(): Outcome = confirm(current())

    private fun confirm(c: Candidate?): Outcome {
        val (row, action) = pending ?: return Outcome.Failed("现在没有等待二次确认的动作")
        pending = null
        if (c == null || row != c.row) {
            return Outcome.Failed("待确认的条目已经变了（多半是刚才那次失败改了队列），请按原键重来")
        }
        val out = apply(c, action.verdict!!)
        if (out is Outcome.Failed) stuck = c.row.key
        return out
    }

    /**
     * 待确认横幅的自报口（spec §8.3）。
     *
     * 横幅过去只从本次 `Outcome.NeedConfirm` 取，`pending` 却活在会话内存里：刷新（`GET /`）后
     * 横幅消失、pending 还在，用户看不见承诺却只要按 Enter 就真的清退。
     * 条目一旦不再是当前卡片就返回 null——那说明状态已经变了，宁可让人重按原键。
     */
    fun pendingConfirmText(card: Candidate? = current()): String? {
        val verdict = viewOf(card).selection?.verdict ?: return null
        return card?.let { confirmText(it, verdict) }
    }

    /** 同一个 Esc 键两种含义：确认态里是取消，平时是跳过（spec §8.3） */
    fun esc(): Outcome = if (pending != null) cancel() else actKey("Esc")

    fun cancel(): Outcome {
        val had = pending != null
        pending = null
        return if (had) Outcome.Notice("已取消，这条还留在卡片上")
        else Outcome.Notice("没有等待确认的动作")
    }

    private fun skip(c: Candidate): Outcome {
        val key = c.row.key
        pending = null
        stuck = null
        if (!skipped.add(key)) dropped[key] = c.row
        pinned.remove(key)
        return Outcome.Advanced(current()?.row?.key)
    }

    private fun decide(c: Candidate, action: Action): Outcome {
        val verdict = action.verdict ?: return Outcome.Failed("这个按键没有对应结论")
        pending = null
        if (verdict.purge) {
            pending = c.row to action
            return Outcome.NeedConfirm(confirmText(c, verdict))
        }
        return apply(c, verdict)
    }

    private fun confirmText(c: Candidate, verdict: Verdict): String =
        "《${c.row.title}》${c.row.year ?: "年份缺失"} 将从预置片库与设备下次开机时清退（判由：${verdict.wire}），" +
            "按 Enter 确认，Esc 取消"

    private fun apply(c: Candidate, verdict: Verdict): Outcome {
        val key = c.row.key
        val intent = ReviewLedger.intentOf(c, verdict, noteOf(c), now())
        val text = runCatching { writers.readLedger() }
            .getOrElse { return Outcome.Failed("台账读不到：${it.message}") }
        val outcome = try {
            ReviewLedger.upsert(text, intent)
        } catch (e: Exception) {
            return Outcome.Failed("台账这一行写不成：${e.message}")
        }
        if (outcome is LedgerOutcome.DuplicateRows) {
            return Outcome.Failed(
                "台账里 [${outcome.key}] 有 ${outcome.lineNos.size} 行（${outcome.lineNos.joinToString("、") { "第 $it 行" }}），" +
                    "工具不改写也不猜：先手工合并那几行再裁"
            )
        }
        // 改判时台账可能已写成，但旧清退行还在。重开后也按盘面补表，不重写台账或重做清退。
        if (outcome is LedgerOutcome.AlreadyRuled && !verdict.purge) {
            val repaired = runCatching {
                val derived = deriveTable(text)
                val changed = writers.readPurgeTable() != derived
                if (changed) writers.writePurgeTable(derived)
                changed
            }.getOrElse { return Outcome.Failed("台账已有裁决、派生表未对齐：${it.message}") }
            pending = null
            pinned.remove(key)
            stuck = null
            return Outcome.Notice(if (repaired) "已补写派生表，未重复写入台账" else "已裁决，未重复写入")
        }
        if (outcome is LedgerOutcome.Written) {
            try {
                writers.writeLedger(outcome.text)
            } catch (e: Exception) {
                return Outcome.Failed("台账没落盘（片库一个字没动）：${e.message}")
            }
        }
        // 台账已经含这个结论（刚写成，或上次 asset 失败后重试读到 AlreadyRuled）：都算本轮点过
        // 简介一起进批次：门槛④ 的吸收判定与卡片用的是同一个模型的同一通道路由
        batch[c.row.key] = Decision(c.row, verdict)
        pending = null
        var warn: String? = null
        if (verdict.purge) {
            val entry = TitleYearPair(c.row.title, c.row.year)
            val purged = runCatching { writers.purgeAsset(entry) }
                .getOrElse { return Outcome.Failed("asset 墓碑写坏：${it.message}") }
            when (purged) {
                is PurgeOutcome.Failed ->
                    return Outcome.Failed("台账已写、片库还没退：${purged.reason}（重试幂等，不用重新裁决）")
                PurgeOutcome.NotInAsset -> warn = NOT_IN_ASSET
                PurgeOutcome.Purged -> Unit
            }
        }
        val rebuildErr = runCatching { writers.writePurgeTable(rebuildTableText()) }.exceptionOrNull()
        if (rebuildErr != null) return Outcome.Failed("台账和片库都落了、派生表没写成：${rebuildErr.message}")
        skipped.remove(key)
        dropped.remove(key)
        pinned.remove(key)
        stuck = null
        return Outcome.Advanced(current()?.row?.key, warn)
    }

    /** 整表派生（spec §10.2）：不是增量追加，labels 才是唯一事实源 */
    fun rebuildTableText(): String = deriveTable(writers.readLedger())

    private fun deriveTable(ledger: String): String =
        ReviewPurgeTable.derive(ReviewLedger.negativesOf(ReviewLedger.parse(ledger)))

    fun startupWarnings(): List<String> = listOfNotNull(PurgeCheck(writers).warning())

    fun sameKeyLinesOf(c: Candidate): List<String> =
        rows.filter { mergeKey(it.title, it.year) != c.row.key && VideoNormalizer.normTitle(it.title) == VideoNormalizer.normTitle(c.row.title) }
            .sortedBy { it.year ?: "" }
            .map { "${it.year ?: "年份缺失"} · ${if (it.live) "活" else "墓碑"} · ${if (it.fromDevice) "设备库" else "预置库"}" }

    fun ruledHintOf(key: String): String? {
        val row = runCatching { ReviewLedger.parse(writers.readLedger()).firstOrNull { it.key == key } }.getOrNull()
            ?: return null
        val base = "已有裁决：${row.verdict.wire}（${row.labeledAt.take(10)}）；本次将改写"
        // 现行结论可能是 keep，但 note 链里留着当初的清退判由——已经清掉的不会因为改判自己回来
        val purgedBefore = row.verdict.purge || Verdict.NEGATIVES.any { row.note.contains("原判 ${it.wire} ") }
        return if (purgedBefore) "$base · 已清退的条目改判成留也不会自动复活，要复活得走人工恢复流程" else base
    }

    fun search(q: String): List<SearchHit> {
        val needle = q.trim()
        if (needle.isEmpty()) return emptyList()
        val all = candidates()
        val queued = activeQueue(all).queue.mapTo(HashSet()) { it.row.key }
        return all.asSequence()
            .filter { it.row.title.contains(needle, ignoreCase = true) }
            .distinctBy { it.row.key }
            .sortedBy { it.row.key }
            .take(MAX_SEARCH_HITS)
            .map { SearchHit(it.row.key, it.row.title, it.row.year, it.ruled, it.row.key in queued) }
            .toList()
    }

    /** 从搜索结果拉回重裁：拉回来的排在卡片流最前 */
    fun pullBack(key: String): Outcome {
        val all = candidates()
        if (activeQueue(all).queue.any { it.row.key == key }) {
            return Outcome.Failed("这条还在队列里，不用拉回")
        }
        val row = dropped.remove(key) ?: all.lastOrNull { it.row.key == key }?.row
            ?: return Outcome.Failed("片库里查无此键 [$key]")
        skipped.remove(key)
        pending = null
        pinned[key] = row
        stuck = null
        return Outcome.Advanced(current()?.row?.key)
    }

    /** 拉库后的全量快照（活 + 墓碑）：重训对照 `compare` 的输入 */
    fun rowsSnapshot(): List<VideoRow> = rows

    /** 本轮点过的裁决（含改判后的最终值）：门槛④ 的分母只能用这个，不能用整本台账 */
    fun batchSnapshot(): List<VerdictRow> = batch.values.map { (row, verdict) ->
        VerdictRow(row.title, row.year, verdict, row.description)
    }

    companion object {
        const val MAX_SEARCH_HITS = 20

        /**
         * 预置库里没有可清退的活行时的实话（spec §9.4 不算欠账、§10.5 回采防线不归本工具）。
         *
         * `NotInAsset` 由 `TombstoneOutcome.NotLive` 映射而来，它同时覆盖「题名+年份从未命中」
         * 与「此前已经清退过（重试/重裁路径）」两种情况——`AssetTombstone` 先滤掉 `live=false`
         * 再判活行，两态在这一层不可区分。措辞必须对两态都说真话。
         */
        const val NOT_IN_ASSET =
            "预置片库里没有可清退的活行（题名+年份没命中，或上一轮已经清退过），这一次没有再打墓碑；" +
                "台账与派生表已写，装机后设备侧照派生表清退。源站换个年份再带回来不在这一次的射程内，" +
                "防回采要靠题名黑名单（spec §10.5），本工具不自动动。"
    }
}
